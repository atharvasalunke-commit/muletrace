/* MuleTrace Dashboard — Warm White & Beige Editorial Ledger (DESIGN.md)
 * Wired to Atharva's latest backend: JWT cookie auth, GET/PUT /api/mode (AUTO_HOLD | SHADOW),
 * GET /api/status, POST /api/cases/{id}/release, /dismiss, /report,
 * GET/POST/DELETE /api/allowlist, GET /api/counters, GET /api/audit,
 * multi-scam simulator, cross-tab reset sync, live streaming & cursor-reactive effects.
 */
(() => {
  const POLL_MS = 2000;
  const MAX_FEED_ROWS = 60;
  const CASH_NODE_ID = "CASH_OUT";

  const MODE_META = {
    SHADOW: {
      prefix: "SHADOW",
      pill: "ONLY WATCHING",
      hint: "Shows what would be held. Nothing is frozen, so scam money can still leave.",
    },
    AUTO_HOLD: {
      prefix: "AUTO HOLD",
      pill: "HOLDING MONEY",
      hint: "Freezes the suspect and holds the scam money. Reset switches back to Auto hold.",
    },
  };

  const state = {
    afterId: 0,
    resetAt: null,
    transactions: [],
    txById: new Set(),
    modelScores: {},
    cases: [],
    newestCaseId: 0,
    newestShadowId: 0,
    selectedCaseId: null,
    selectedCase: null,
    viewMode: "all", // "all" | "case"
    autoSwitchedCaseId: null,
    accountFilter: "all",
    consoleTab: "transfers",
    rolloutMode: "AUTO_HOLD",
    allowlist: [],
    counters: { redis: "—", accounts: [] },
    auditLogs: [],
    polling: false,
    cy: null,
    toastTimer: null,
    modePopupTimer: null,
    streamActiveUntil: 0,
    streamTimer: null,
    busyCount: 0,
    initialLoadDone: false,
    hasLoadedOnce: false,
    freshTxIds: new Map(),
    prevKpis: { held: null, source: null, lost: null, cases: null },
    layoutSig: "",
    pendingModal: null, // { kind: 'release' | 'dismiss', caseId, accountId?, name? }
    edgeFlowRaf: null,
    edgeFlowOffset: 0,
    lastEdgeFlowTick: 0,
  };

  const prefersReducedMotion = () => window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  const hasFinePointer = () => window.matchMedia && window.matchMedia("(hover: hover) and (pointer: fine)").matches;
  const el = (id) => document.getElementById(id);

  function formatINR(value) {
    const num = Number(value ?? 0);
    const hasFraction = Math.abs(num % 1) > 0.001;
    return "₹" + num.toLocaleString("en-IN", {
      minimumFractionDigits: hasFraction ? 2 : 0,
      maximumFractionDigits: 2,
    });
  }

  function formatTime(iso) {
    if (!iso) return "—";
    const match = String(iso).match(/T(\d{2}:\d{2}:\d{2})/);
    return match ? match[1] : String(iso);
  }

  function showToast(message, kind = "info") {
    const toast = el("toast");
    toast.textContent = message;
    toast.className = "toast" + (kind === "error" ? " toast-error" : kind === "ok" ? " toast-ok" : "");
    clearTimeout(state.toastTimer);
    state.toastTimer = setTimeout(() => toast.classList.add("hidden"), 4000);
  }

  function setPollStatus(mode, text) {
    el("poll-dot").className = "dot " + (mode === "live" ? "dot-live" : mode === "err" ? "dot-err" : "dot-idle");
    el("poll-label").textContent = text;
  }

  function syncViewToggle() {
    el("btn-view-all").classList.toggle("active", state.viewMode === "all");
    el("btn-view-case").classList.toggle("active", state.viewMode === "case");
  }

  function showModePopup(mode, meta) {
    const popup = el("mode-popup");
    const title = el("mode-popup-title");
    const sub = el("mode-popup-sub");
    if (!popup || !title || !sub) return;
    popup.dataset.rollout = mode;
    title.textContent = `${meta.prefix} · ${meta.pill}`;
    sub.textContent = meta.hint;
    popup.classList.remove("hidden", "is-leaving", "is-entering");
    void popup.offsetWidth;
    popup.classList.add("is-entering");
    clearTimeout(state.modePopupTimer);
    state.modePopupTimer = setTimeout(() => {
      popup.classList.remove("is-entering");
      popup.classList.add("is-leaving");
      setTimeout(() => popup.classList.add("hidden"), 250);
    }, 2800);
  }

  function syncRolloutUI(animateSwitch = false) {
    document.querySelectorAll("[data-mode]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.mode === state.rolloutMode);
    });
    const meta = MODE_META[state.rolloutMode] || MODE_META.AUTO_HOLD;
    el("mode-hint").textContent = meta.hint;
    const pillText = el("mode-state-text");
    if (pillText) pillText.textContent = meta.pill;
    const opsBar = el("ops-bar");
    if (opsBar) opsBar.dataset.rollout = state.rolloutMode;
    document.body.dataset.rollout = state.rolloutMode;

    if (animateSwitch) {
      const pill = el("mode-state-pill");
      if (pill && !prefersReducedMotion()) {
        pill.classList.remove("is-popping");
        void pill.offsetWidth;
        pill.classList.add("is-popping");
      }
      showModePopup(state.rolloutMode, meta);
    }
  }

  function setConsoleLoading(active) {
    state.busyCount = Math.max(0, state.busyCount + (active ? 1 : -1));
    const loader = el("console-loader");
    if (loader) loader.classList.toggle("is-active", state.busyCount > 0);
  }

  function markStreamActive(durationMs = 3600, label = "IN-FLIGHT") {
    state.streamActiveUntil = Math.max(state.streamActiveUntil, Date.now() + durationMs);
    const bar = el("feed-stream-bar");
    const pill = el("feed-live-pill");
    const text = el("feed-live-text");
    if (bar) bar.classList.add("is-streaming");
    if (pill) pill.classList.remove("hidden");
    if (text) text.textContent = label;
    clearTimeout(state.streamTimer);
    const wait = Math.max(200, state.streamActiveUntil - Date.now());
    state.streamTimer = setTimeout(() => {
      if (Date.now() >= state.streamActiveUntil) {
        if (bar) bar.classList.remove("is-streaming");
        if (pill) pill.classList.add("hidden");
      }
    }, wait);
  }

  function setBtnLoading(id, busy) {
    const b = el(id);
    if (!b) return;
    b.classList.toggle("is-loading", busy);
    b.disabled = busy;
  }

  function renderSkeletonRows(tbody, colWidths, rowCount = 4) {
    tbody.replaceChildren();
    for (let r = 0; r < rowCount; r++) {
      const tr = document.createElement("tr");
      tr.className = "skel-row";
      colWidths.forEach((w) => {
        const td = document.createElement("td");
        const bar = document.createElement("span");
        bar.className = "skel-block";
        bar.style.width = `${w}px`;
        td.appendChild(bar);
        tr.appendChild(td);
      });
      tbody.appendChild(tr);
    }
  }

  function makeReasonIcon(index) {
    const ns = "http://www.w3.org/2000/svg";
    const svg = document.createElementNS(ns, "svg");
    svg.setAttribute("width", "15");
    svg.setAttribute("height", "15");
    svg.setAttribute("viewBox", "0 0 24 24");
    svg.setAttribute("fill", "none");
    svg.setAttribute("stroke", "currentColor");
    svg.setAttribute("stroke-width", "2");
    svg.setAttribute("stroke-linecap", "round");
    svg.setAttribute("stroke-linejoin", "round");
    const p = document.createElementNS(ns, "path");
    if (index % 2 === 0) {
      p.setAttribute("d", "M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z");
      const l1 = document.createElementNS(ns, "line");
      l1.setAttribute("x1", "12"); l1.setAttribute("y1", "9"); l1.setAttribute("x2", "12"); l1.setAttribute("y2", "13");
      const l2 = document.createElementNS(ns, "line");
      l2.setAttribute("x1", "12"); l2.setAttribute("y1", "17"); l2.setAttribute("x2", "12.01"); l2.setAttribute("y2", "17");
      svg.append(p, l1, l2);
    } else {
      p.setAttribute("d", "M6 3v12M18 9a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM6 21a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM18 9a9 9 0 0 1-9 9");
      svg.appendChild(p);
    }
    return svg;
  }

  async function apiFetch(path, options = {}) {
    const headers = options.body
      ? { "Content-Type": "application/json", ...(options.headers || {}) }
      : options.headers;
    const res = await fetch(path, { ...options, headers });
    if (res.status === 401) {
      location.href = "/login";
      const err = new Error("Unauthorized");
      err.status = 401;
      throw err;
    }
    const text = await res.text();
    let data = null;
    if (text) {
      try { data = JSON.parse(text); } catch { data = null; }
    }
    if (!res.ok) {
      const err = new Error((data && data.error) || `Request failed (${res.status})`);
      err.status = res.status;
      throw err;
    }
    return data;
  }

  function initGraph() {
    if (typeof cytoscape === "undefined") {
      el("graph-empty").textContent = "Cytoscape.js failed to load. Check internet connection (CDN) and reload.";
      return;
    }
    state.cy = cytoscape({
      container: el("cy"),
      wheelSensitivity: 0.25,
      style: [
        {
          selector: "node",
          style: {
            "label": "data(label)",
            "color": "#1C1917",
            "font-family": "Manrope, sans-serif",
            "font-size": 10.5,
            "font-weight": 700,
            "line-height": 1.32,
            "text-wrap": "wrap",
            "text-max-width": 86,
            "text-valign": "center",
            "text-halign": "center",
            "background-color": "#FFFFFF",
            "border-width": 2,
            "border-color": "#8A7F72",
            "width": 60,
            "height": 60,
          },
        },
        { selector: 'node[role="VERIFIED"]', style: { "background-color": "#ECFDF3", "border-color": "#067647", "border-width": 2.5, "color": "#054F31", "width": 74, "height": 74 } },
        { selector: 'node[role="VICTIM"]', style: { "background-color": "#FFFFFF", "border-color": "#575049", "border-width": 2.5, "width": 68, "height": 68 } },
        { selector: 'node[role="SUSPECT_RELEASED"]', style: { "background-color": "#ECFDF3", "border-color": "#067647", "border-width": 2.5, "color": "#054F31", "width": 78, "height": 78 } },
        { selector: 'node[role="SUSPECT"]', style: { "background-color": "#FEF2F2", "border-color": "#B42318", "border-width": 3, "color": "#7A1912", "width": 84, "height": 84 } },
        { selector: 'node[role="MULE_HELD"]', style: { "background-color": "#FFFBEB", "border-color": "#B45309", "border-width": 2.5, "color": "#78350F", "width": 80, "height": 80 } },
        { selector: 'node[role="MULE_CLEAR"]', style: { "background-color": "#F2ECE1", "border-color": "#8A7F72", "border-style": "dashed", "border-width": 2, "color": "#575049", "width": 68, "height": 68 } },
        { selector: 'node[role="BLOCKED_TARGET"]', style: { "background-color": "#FFFFFF", "border-color": "#A3988A", "border-width": 2, "color": "#575049", "width": 62, "height": 62 } },
        { selector: 'node[role="CASH_OUT"]', style: { "shape": "diamond", "background-color": "#FFFFFF", "border-color": "#3E2723", "border-width": 2.5, "color": "#3E2723", "font-size": 9.5, "width": 88, "height": 60 } },
        {
          selector: "edge",
          style: {
            "curve-style": "straight",
            "target-arrow-shape": "triangle",
            "arrow-scale": 0.95,
            "width": 1.8,
            "line-color": "#8A7F72",
            "target-arrow-color": "#8A7F72",
            "label": "data(label)",
            "font-family": "JetBrains Mono, monospace",
            "font-size": 10,
            "font-weight": 600,
            "color": "#1C1917",
            "text-rotation": "none",
            "text-background-shape": "roundrectangle",
            "text-background-color": "#FFFFFF",
            "text-background-opacity": 0.96,
            "text-background-padding": 4,
            "text-border-width": 1,
            "text-border-opacity": 0.9,
            "text-border-color": "#DED4C3",
          },
        },
        { selector: 'edge[kind="SOURCE"]', style: { "width": 2.4, "line-color": "#575049", "target-arrow-color": "#575049", "color": "#1C1917", "line-style": "dashed", "line-dash-pattern": [8, 6], "text-border-color": "#A3988A" } },
        { selector: 'edge[kind="CASE"]', style: { "width": 2.4, "line-color": "#B45309", "target-arrow-color": "#B45309", "color": "#92400E", "line-style": "dashed", "line-dash-pattern": [8, 6], "text-border-color": "#D97706" } },
        { selector: 'edge[kind="WITHDRAWAL"]', style: { "width": 2.2, "line-color": "#3E2723", "target-arrow-color": "#3E2723", "color": "#3E2723", "line-style": "dashed", "line-dash-pattern": [5, 5], "text-border-color": "#575049" } },
        { selector: 'edge[kind="BLOCKED"]', style: { "width": 2.2, "line-style": "dashed", "line-dash-pattern": [6, 5], "line-color": "#B42318", "target-arrow-color": "#B42318", "color": "#B42318", "text-border-color": "#F0A29A" } },
      ],
    });
    startEdgeFlowLoop();
  }

  function startEdgeFlowLoop() {
    if (prefersReducedMotion() || state.edgeFlowRaf) return;
    const step = (ts) => {
      state.edgeFlowRaf = requestAnimationFrame(step);
      if (!state.cy || ts - state.lastEdgeFlowTick < 50) return;
      state.lastEdgeFlowTick = ts;
      const activeEdges = state.cy.edges('[kind="CASE"], [kind="SOURCE"], [kind="WITHDRAWAL"]');
      if (activeEdges.length === 0) return;
      state.edgeFlowOffset = (state.edgeFlowOffset + 1.2) % 28;
      activeEdges.style("line-dash-offset", -state.edgeFlowOffset);
    };
    state.edgeFlowRaf = requestAnimationFrame(step);
  }

  function buildNodeRole(accInfo, isBlockedTarget = false) {
    if (accInfo) {
      if (accInfo.role === "VICTIM") return "VICTIM";
      if (accInfo.role === "SUSPECT") return isFrozen(accInfo) ? "SUSPECT" : "SUSPECT_RELEASED";
      if (accInfo.role === "MULE") return Number(accInfo.heldAmount) > 0 ? "MULE_HELD" : "MULE_CLEAR";
    }
    return isBlockedTarget ? "BLOCKED_TARGET" : "NORMAL";
  }

  function renderGraph() {
    if (!state.cy) return;
    const caseDetail = state.selectedCase;
    const caseAccMap = new Map();
    const caseTxIds = new Set();
    const suspectIds = new Set();
    const victimIds = new Set();
    if (caseDetail) {
      for (const acc of caseDetail.accounts || []) {
        const key = String(acc.id);
        caseAccMap.set(key, acc);
        if (acc.role === "SUSPECT") suspectIds.add(key);
        if (acc.role === "VICTIM") victimIds.add(key);
      }
      for (const tr of caseDetail.transfers || []) caseTxIds.add(tr.id);
    }

    const useCaseOnly = state.viewMode === "case" && caseDetail;
    const nodesMap = new Map();
    const edgesList = [];
    let completedCount = 0;
    let blockedCount = 0;

    const addNode = (id, rawName, isBlockedTarget = false) => {
      const key = String(id);
      if (nodesMap.has(key)) return;
      if (key === CASH_NODE_ID) {
        nodesMap.set(key, { data: { id: key, label: "CASH OUT", role: "CASH_OUT" } });
        return;
      }
      const info = caseAccMap.get(key);
      const displayName = (info && info.name) || rawName || `#${key}`;
      const verified = isVerified(key);
      let role = buildNodeRole(info, isBlockedTarget);
      if (verified && role === "NORMAL") role = "VERIFIED";
      let label = (verified ? "✓ " : "") + displayName;
      if (role === "VERIFIED") label += "\nVERIFIED";
      if (info && info.role === "VICTIM") label += "\nACTIVE";
      else if (info && info.role === "SUSPECT") {
        label += isFrozen(info) ? `\n${info.status}\n${formatINR(info.heldAmount)}` : "\nACTIVE\nReleased";
      } else if (info && info.role === "MULE") {
        label += Number(info.heldAmount) > 0 ? `\n${caseDetail.shadow ? "Would hold" : "Held"} ${formatINR(info.heldAmount)}` : "\n₹0 held";
      }
      nodesMap.set(key, { data: { id: key, label, role } });
    };

    const edgeKind = (tr, isCaseEdge) => {
      if (tr.status === "BLOCKED") return "BLOCKED";
      if (tr.type === "WITHDRAWAL" || tr.to == null) return "WITHDRAWAL";
      if (isCaseEdge && victimIds.has(String(tr.from))) return "SOURCE";
      if (isCaseEdge) return "CASE";
      return "NORMAL";
    };

    if (useCaseOnly) {
      for (const acc of caseDetail.accounts || []) addNode(acc.id, acc.name);
      for (const tr of caseDetail.transfers || []) {
        const fromId = String(tr.from);
        const toId = tr.type === "WITHDRAWAL" || tr.to == null ? CASH_NODE_ID : String(tr.to);
        addNode(fromId);
        addNode(toId);
        const lbl = tr.status === "BLOCKED" ? `BLOCKED ${formatINR(tr.amount)}` : formatINR(tr.amount);
        edgesList.push({ data: { id: `tx-${tr.id}`, source: fromId, target: toId, label: lbl, kind: edgeKind(tr, true) } });
        if (tr.status === "BLOCKED") blockedCount++; else completedCount++;
      }
      for (const tx of state.transactions) {
        if (tx.status === "BLOCKED" && suspectIds.has(String(tx.from)) && !caseTxIds.has(tx.id)) {
          const fromId = String(tx.from);
          const toId = tx.to == null ? CASH_NODE_ID : String(tx.to);
          addNode(toId, tx.toName, true);
          edgesList.push({ data: { id: `tx-${tx.id}`, source: fromId, target: toId, label: `BLOCKED ${formatINR(tx.amount)}`, kind: "BLOCKED" } });
          blockedCount++;
        }
      }
    } else {
      for (const tx of state.transactions) {
        const fromId = String(tx.from);
        const toId = tx.type === "WITHDRAWAL" || tx.to == null ? CASH_NODE_ID : String(tx.to);
        addNode(fromId, tx.fromName);
        addNode(toId, tx.toName, tx.status === "BLOCKED");
        const lbl = tx.status === "BLOCKED" ? `BLOCKED ${formatINR(tx.amount)}` : formatINR(tx.amount);
        edgesList.push({ data: { id: `tx-${tx.id}`, source: fromId, target: toId, label: lbl, kind: edgeKind(tx, caseTxIds.has(tx.id)) } });
        if (tx.status === "BLOCKED") blockedCount++; else completedCount++;
      }
    }

    // Join multiple payments between the same two accounts so labels don't overlap (from Atharva)
    const amounts = new Map([...((caseDetail && caseDetail.transfers) || []), ...state.transactions]
      .map((t) => [`tx-${t.id}`, Number(t.amount)]));
    const joined = new Map();
    for (const edge of edgesList) {
      const key = `${edge.data.source}|${edge.data.target}|${edge.data.kind}`;
      const first = joined.get(key);
      if (!first) {
        joined.set(key, { edge, total: amounts.get(edge.data.id), count: 1 });
        continue;
      }
      first.total += amounts.get(edge.data.id);
      first.count++;
      first.edge.data.label = `${edge.data.kind === "BLOCKED" ? "BLOCKED " : ""}${formatINR(first.total)} (${first.count} payments)`;
    }
    edgesList.splice(0, edgesList.length, ...[...joined.values()].map((j) => j.edge));

    const totalElements = nodesMap.size + edgesList.length;
    el("graph-empty").classList.toggle("hidden", totalElements > 0);
    renderSource();
    el("graph-sub").textContent = useCaseOnly
      ? `${caseName(caseDetail)} trail · ${nodesMap.size} accounts · ${completedCount} completed · ${blockedCount} blocked`
      : totalElements === 0
        ? "No payments yet"
        : `${nodesMap.size} accounts · ${completedCount} completed · ${blockedCount} blocked`;

    if (useCaseOnly) {
      const positions = new Map();
      const victims = [], suspects = [], mules = [], blockedTargets = [];
      for (const node of nodesMap.values()) {
        const r = node.data.role;
        if (r === "VICTIM") victims.push(node.data.id);
        else if (r === "SUSPECT" || r === "SUSPECT_RELEASED") suspects.push(node.data.id);
        else if (r === "MULE_HELD" || r === "MULE_CLEAR") mules.push(node.data.id);
        else if (r === "BLOCKED_TARGET") blockedTargets.push(node.data.id);
      }
      const rowLayout = (ids, y, stepX, centerX = 0) => {
        const startX = centerX - ((ids.length - 1) * stepX) / 2;
        ids.forEach((id, i) => positions.set(id, { x: startX + i * stepX, y }));
      };
      rowLayout(victims, 0, 160);
      rowLayout(suspects, 145, 160);
      rowLayout(mules, 290, 145);
      blockedTargets.forEach((id, i) => positions.set(id, { x: 265 + i * 110, y: 145 }));
      if (nodesMap.has(CASH_NODE_ID)) {
        const wdEdge = edgesList.find((e) => e.data.target === CASH_NODE_ID);
        const anchor = wdEdge && positions.get(wdEdge.data.source);
        positions.set(CASH_NODE_ID, { x: anchor ? anchor.x : 0, y: 405 });
      }
      for (const node of nodesMap.values()) {
        node.position = positions.get(node.data.id) || { x: 0, y: 0 };
      }
    }

    const elements = [...nodesMap.values(), ...edgesList];
    const sig = [...nodesMap.keys()].sort().join(",") + "|" + edgesList.map((e) => e.data.id).sort().join(",") + "|" + state.viewMode + "|" + (caseDetail ? caseDetail.id : "none");
    const needsLayout = elements.length > 0 && sig !== state.layoutSig;
    const savedPos = new Map();
    if (!needsLayout && !useCaseOnly) state.cy.nodes().forEach((n) => savedPos.set(n.id(), { ...n.position() }));

    state.cy.batch(() => {
      state.cy.elements().remove();
      if (elements.length > 0) {
        if (!needsLayout && !useCaseOnly) {
          for (const elObj of elements) {
            if (elObj.data && savedPos.has(elObj.data.id)) elObj.position = savedPos.get(elObj.data.id);
          }
        }
        state.cy.add(elements);
      }
    });

    if (needsLayout) {
      state.layoutSig = sig;
      state.cy.resize();
      if (useCaseOnly) state.cy.fit(undefined, 44);
      else {
        state.cy.layout({ name: "cose", padding: 40, nodeRepulsion: () => 9500, idealEdgeLength: () => 125, animate: false }).run();
        state.cy.fit(undefined, 38);
      }
    }
  }

  function tickKpi(id, nextVal, key) {
    const node = el(id);
    const prev = state.prevKpis[key];
    state.prevKpis[key] = nextVal;
    if (prev !== null && prev !== nextVal && !prefersReducedMotion()) {
      node.classList.remove("kpi-tick");
      void node.offsetWidth;
      node.classList.add("kpi-tick");
    }
  }

  function setMeter(id, pct) {
    const node = el(id);
    if (!node) return;
    node.style.width = `${Math.max(0, Math.min(100, Number(pct) || 0)).toFixed(1)}%`;
  }

  function isVerified(accountId) {
    return state.allowlist.some((a) => a.accountId === Number(accountId));
  }

  function verifiedBadge() {
    const badge = document.createElement("span");
    badge.className = "badge badge-active";
    badge.textContent = "✓ Verified";
    badge.style.whiteSpace = "nowrap";
    return badge;
  }

  function makeAcctChip(label, cls = "", accountId = null) {
    const wrap = document.createElement("span");
    wrap.className = "acct-cell";
    const chip = document.createElement("span");
    chip.className = "acct-chip" + (cls ? " " + cls : "");
    const clean = String(label || "?").replace(/[^A-Za-z0-9]/g, "").slice(0, 2).toUpperCase() || "?";
    chip.textContent = clean;
    const txt = document.createElement("span");
    txt.className = "acct-name";
    txt.textContent = label;
    wrap.append(chip, txt);
    if (accountId != null) {
      const num = document.createElement("span");
      num.className = "mono muted-text";
      num.style.whiteSpace = "nowrap";
      num.textContent = `A/C ${accountId}`;
      wrap.appendChild(num);
      if (isVerified(accountId)) wrap.appendChild(verifiedBadge());
    }
    return wrap;
  }

  function makeMiniBar(pct, fillCls) {
    const bar = document.createElement("span");
    bar.className = "mini-bar";
    const fill = document.createElement("span");
    fill.className = "mini-bar-fill " + fillCls;
    fill.style.width = `${Math.max(4, Math.min(100, Number(pct) || 0)).toFixed(1)}%`;
    bar.appendChild(fill);
    return bar;
  }

  function renderKpis() {
    const shadow = Boolean(state.selectedCase && state.selectedCase.shadow);
    const casesStr = String(state.cases.filter((x) => Boolean(x.shadow) === shadow).length);
    const label = (id, text) => { el(id).closest("article").querySelector(".kpi-label").textContent = text; };
    label("kpi-held", shadow ? "Would be held (shadow mode)" : "Money held (saved)");
    label("kpi-cases", shadow ? "Shadow alerts" : "Cases");
    el("kpi-cases").textContent = casesStr;
    tickKpi("kpi-cases", casesStr, "cases");
    const c = state.selectedCase;
    const checkEl = el("kpi-check-sub");
    const gauge = el("risk-gauge-fill");
    if (!c) {
      el("kpi-source").textContent = "₹0";
      el("kpi-source-sub").textContent = "No active case";
      el("kpi-held").textContent = "₹0";
      el("kpi-held-sub").textContent = "People can still use their own money";
      el("kpi-withdrawn").textContent = "₹0";
      tickKpi("kpi-source", "₹0", "source");
      tickKpi("kpi-held", "₹0", "held");
      tickKpi("kpi-withdrawn", "₹0", "lost");
      setMeter("meter-held", 0);
      setMeter("meter-lost", 0);
      setMeter("meter-source", 0);
      setMeter("meter-loss-only", 0);
      setMeter("risk-gauge-fill", 0);
      if (gauge) gauge.classList.remove("is-flagged");
      checkEl.textContent = "Scam amount = held + withdrawn";
      checkEl.className = "kpi-sub mono";
      el("kpi-risk-sub").textContent = "Threshold: 0.80";
      return;
    }
    const src = Number(c.sourceAmount);
    const held = Number(c.heldAmount);
    const lost = Number(c.withdrawnAmount);
    const heldPct = src > 0 ? (held / src) * 100 : 0;
    const lostPct = src > 0 ? (lost / src) * 100 : 0;
    const pct = Math.round(heldPct);
    const riskScore = Number(c.riskScore || 0);

    const srcStr = formatINR(src);
    const heldStr = formatINR(held);
    const lostStr = formatINR(lost);
    el("kpi-source").textContent = srcStr;
    el("kpi-source-sub").textContent = `${caseName(c)} · ${c.status}`;
    el("kpi-held").textContent = heldStr;
    el("kpi-held-sub").textContent = shadow
      ? `Nothing is really held.${c.sentAfterAlert > 0 ? ` ${formatINR(c.sentAfterAlert)} more left after the alert` : ""}`
      : `${pct}% protected · own funds stay usable`;
    el("kpi-withdrawn").textContent = lostStr;
    tickKpi("kpi-source", srcStr, "source");
    tickKpi("kpi-held", heldStr, "held");
    tickKpi("kpi-withdrawn", lostStr, "lost");
    setMeter("meter-held", heldPct);
    setMeter("meter-lost", lostPct);
    setMeter("meter-source", src > 0 ? 100 : 0);
    setMeter("meter-loss-only", lostPct);
    setMeter("risk-gauge-fill", riskScore * 100);
    if (gauge) gauge.classList.toggle("is-flagged", riskScore >= 0.80);

    const diff = src - (held + lost);
    if (Math.abs(diff) < 0.01) {
      checkEl.textContent = `✓ ${formatINR(held)} + ${formatINR(lost)} = ${formatINR(src)}`;
      checkEl.className = "kpi-sub mono check-ok";
    } else if (diff > 0) {
      checkEl.textContent = `Released ${formatINR(diff)} · held ${formatINR(held)} + lost ${formatINR(lost)}`;
      checkEl.className = "kpi-sub mono check-released";
    } else {
      checkEl.textContent = `Mismatch: ${formatINR(held + lost)} vs ${formatINR(src)}`;
      checkEl.className = "kpi-sub mono check-bad";
    }
    el("kpi-risk-sub").textContent = `Selected score ${Number(c.riskScore).toFixed(2)} · threshold 0.80`;
  }

  function renderCasesList() {
    const list = el("cases-list");
    list.replaceChildren();
    if (state.cases.length === 0) {
      const p = document.createElement("p");
      p.className = "muted-empty";
      p.textContent = state.rolloutMode === "SHADOW"
        ? "Nothing flagged yet. Shadow mode will show here what it would hold."
        : "No cases yet.";
      list.appendChild(p);
      return;
    }
    for (const c of state.cases) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "case-item" + (c.id === state.selectedCaseId ? " selected" : "");
      btn.addEventListener("click", async () => {
        state.selectedCaseId = c.id;
        await refreshSelectedCase();
        renderCasesList();
        renderKpis();
        renderGraph();
      });
      const left = document.createElement("div");
      const title = document.createElement("div");
      title.className = "case-item-title";
      title.textContent = `${caseName(c)}: ${c.suspectName || `Account #${c.suspectAccountId}`}`;
      const meta = document.createElement("div");
      meta.className = "case-item-meta";
      meta.textContent = `${c.status} · Score ${Number(c.riskScore).toFixed(2)} · Lost ${formatINR(c.withdrawnAmount)}`;
      left.append(title, meta);
      const amt = document.createElement("div");
      amt.className = "case-item-amt";
      amt.textContent = c.shadow ? `would hold ${formatINR(c.heldAmount)}` : `${formatINR(c.heldAmount)} held`;
      btn.append(left, amt);
      list.appendChild(btn);
    }
  }

  function renderCaseDetail() {
    const panel = el("case-detail");
    const c = state.selectedCase;
    if (!c) {
      panel.classList.add("hidden");
      return;
    }
    panel.classList.remove("hidden");

    el("case-title").textContent = caseName(c);
    el("th-held").textContent = c.shadow ? "Would hold" : "Held";
    // a shadow alert is not a saved case, so there is nothing to release or write a report on
    document.querySelector("#case-detail .report-footer").classList.toggle("hidden", Boolean(c.shadow));
    const badge = el("case-status-badge");
    badge.textContent = c.status;
    badge.className = "badge " + (c.shadow ? "badge-shadow_alert" : c.status === "CLOSED" ? "badge-closed" : "badge-open");
    el("btn-dismiss").classList.toggle("hidden", c.status !== "OPEN");

    const consEl = el("case-conservation");
    const releasedAmt = Number(c.sourceAmount) - (Number(c.heldAmount) + Number(c.withdrawnAmount));
    if (releasedAmt > 0.01) {
      consEl.textContent = `scam ${formatINR(c.sourceAmount)} = held ${formatINR(c.heldAmount)} + lost ${formatINR(c.withdrawnAmount)} + released ${formatINR(releasedAmt)}`;
      consEl.className = "conservation mono released";
    } else {
      consEl.textContent = `scam ${formatINR(c.sourceAmount)} = ${c.shadow ? "would hold" : "held"} ${formatINR(c.heldAmount)} + lost ${formatINR(c.withdrawnAmount)}`;
      consEl.className = "conservation mono";
    }
    el("case-risk-val").textContent = Number(c.riskScore).toFixed(2);

    const reasonsList = el("case-reasons");
    reasonsList.replaceChildren();
    const reasons = c.reasons && c.reasons.length ? c.reasons : ["No reasons returned by model."];
    reasons.forEach((r, idx) => {
      const card = document.createElement("div");
      card.className = "reason-card";
      const iconWrap = document.createElement("span");
      iconWrap.className = "reason-icon";
      iconWrap.appendChild(makeReasonIcon(idx));
      const text = document.createElement("span");
      text.textContent = r;
      card.append(iconWrap, text);
      reasonsList.appendChild(card);
    });

    const allAccounts = c.accounts || [];
    el("cnt-all").textContent = String(allAccounts.length);
    el("cnt-frozen").textContent = String(allAccounts.filter(isFrozen).length);
    el("cnt-mule").textContent = String(allAccounts.filter((a) => a.role === "MULE").length);
    el("cnt-held").textContent = String(allAccounts.filter((a) => Number(a.heldAmount) > 0).length);
    el("cnt-victim").textContent = String(allAccounts.filter((a) => a.role === "VICTIM").length);

    const activeFilter = state.accountFilter;
    document.querySelectorAll("#account-filters .filter-tab").forEach((tab) => {
      const isActive = tab.dataset.filter === activeFilter;
      tab.classList.toggle("active", isActive);
      tab.setAttribute("aria-selected", String(isActive));
    });

    const filtered = allAccounts.filter((acc) => {
      if (activeFilter === "frozen") return isFrozen(acc);
      if (activeFilter === "mule") return acc.role === "MULE";
      if (activeFilter === "held") return Number(acc.heldAmount) > 0;
      if (activeFilter === "victim") return acc.role === "VICTIM";
      return true;
    });

    const tbody = el("case-accounts-body");
    tbody.replaceChildren();
    if (filtered.length === 0) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 5;
      td.className = "muted-empty";
      td.textContent = `No accounts match '${activeFilter}'.`;
      tr.appendChild(td);
      tbody.appendChild(tr);
      return;
    }

    const maxHeld = Math.max(1, ...filtered.map((a) => Number(a.heldAmount || 0)));
    for (const acc of filtered) {
      const tr = document.createElement("tr");
      let chipCls = "";
      if (isFrozen(acc)) { tr.className = "row-frozen"; chipCls = "chip-frozen"; }
      else if (acc.role === "VICTIM") { tr.className = "row-victim"; }
      else if (acc.role === "SUSPECT") { tr.className = "row-released"; chipCls = "chip-released"; }
      else if (Number(acc.heldAmount) > 0) { tr.className = "row-mule-held"; chipCls = "chip-mule"; }
      else { tr.className = "row-mule-clear"; }

      const tdName = document.createElement("td");
      tdName.appendChild(makeAcctChip(acc.name || "Account", chipCls, acc.id));

      const tdRole = document.createElement("td");
      const rBadge = document.createElement("span");
      rBadge.className = "badge badge-" + String(acc.role || "mule").toLowerCase();
      rBadge.textContent = acc.role;
      tdRole.appendChild(rBadge);

      const tdStatus = document.createElement("td");
      const sBadge = document.createElement("span");
      sBadge.className = "badge " + (isFrozen(acc) ? "badge-frozen" : "badge-active");
      sBadge.textContent = acc.status;
      tdStatus.appendChild(sBadge);

      const tdHeld = document.createElement("td");
      tdHeld.className = "num mono " + (Number(acc.heldAmount) === 0 ? "muted-text" : "");
      const heldVal = Number(acc.heldAmount || 0);
      if (heldVal > 0) {
        const wrap = document.createElement("span");
        wrap.className = "bar-cell";
        wrap.append(makeMiniBar((heldVal / maxHeld) * 100, isFrozen(acc) ? "fill-high" : "fill-held"), document.createTextNode(formatINR(heldVal)));
        tdHeld.appendChild(wrap);
      } else {
        tdHeld.textContent = formatINR(0);
      }

      const tdAct = document.createElement("td");
      tdAct.className = "num";
      if (!c.shadow && acc.role !== "VICTIM" && (Number(acc.heldAmount) > 0 || acc.status === "FROZEN")) {
        const relBtn = document.createElement("button");
        relBtn.type = "button";
        relBtn.className = "btn btn-release";
        relBtn.textContent = "Release";
        relBtn.addEventListener("click", () => openReleaseModal(c.id, acc));
        tdAct.appendChild(relBtn);
      }

      tr.append(tdName, tdRole, tdStatus, tdHeld, tdAct);
      tbody.appendChild(tr);
    }
  }

  function renderConsoleTabs() {
    el("cnt-tx").textContent = String(state.transactions.length);
    el("cnt-allowlist").textContent = String(state.allowlist.length);
    el("cnt-counters").textContent = String((state.counters.accounts || []).filter((a) => a.transfersOut > 0 || a.transfersIn > 0).length);
    el("cnt-audit").textContent = String(state.auditLogs.length);

    document.querySelectorAll(".console-tabs .filter-tab").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.tab === state.consoleTab);
    });
    ["transfers", "allowlist", "counters", "audit"].forEach((name) => {
      el("tab-" + name).classList.toggle("hidden", state.consoleTab !== name);
    });

    const subs = {
      transfers: `${state.transactions.length} payments, newest first`,
      allowlist: `${state.allowlist.length} verified account(s), never flagged as a suspect`,
      counters: `Last 24 hours, counted in Redis (${state.counters.redis || "—"})`,
      audit: `${state.auditLogs.length} recent action(s)`,
    };
    el("console-sub").textContent = subs[state.consoleTab] || "";
  }

  function renderFeed() {
    const tbody = el("feed-body");
    if (!state.hasLoadedOnce && state.transactions.length === 0) {
      renderSkeletonRows(tbody, [34, 62, 82, 92, 66, 76, 76, 70, 50], 5);
      return;
    }
    tbody.replaceChildren();
    if (state.transactions.length === 0) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 9;
      td.className = "muted-empty";
      td.textContent = "No payments yet.";
      tr.appendChild(td);
      tbody.appendChild(tr);
      return;
    }
    const now = Date.now();
    for (const [id, exp] of state.freshTxIds) {
      if (exp <= now) state.freshTxIds.delete(id);
    }
    const recentRows = state.transactions.slice(-MAX_FEED_ROWS).reverse();
    const maxAmt = Math.max(1, ...recentRows.map((t) => Number(t.amount || 0)));
    for (const tx of recentRows) {
      const tr = document.createElement("tr");
      const score = tx.riskScore == null ? null : Number(tx.riskScore);
      const high = score != null && score >= 0.80;
      const mid = score != null && score >= 0.40 && score < 0.80;
      const isCashOut = tx.type === "WITHDRAWAL" || tx.to == null;
      if (state.freshTxIds.has(tx.id)) {
        tr.className = (high || tx.status === "BLOCKED") ? "tx-fresh-alert" : "tx-fresh";
      }

      const tdId = document.createElement("td");
      tdId.className = "mono muted-text";
      tdId.textContent = `#${tx.id}`;

      const tdTime = document.createElement("td");
      tdTime.className = "mono muted-text";
      tdTime.textContent = formatTime(tx.createdAt);

      const tdFrom = document.createElement("td");
      tdFrom.appendChild(makeAcctChip(tx.fromName || "Account", high ? "chip-frozen" : "", tx.from));

      const tdTo = document.createElement("td");
      const arrow = document.createElement("span");
      arrow.className = "dir-arrow";
      arrow.textContent = "→";
      const toNode = makeAcctChip(isCashOut ? "CASH OUT" : (tx.toName || "Account"), isCashOut ? "chip-cash" : (tx.status === "BLOCKED" ? "chip-frozen" : ""), isCashOut ? null : tx.to);
      toNode.prepend(arrow);
      tdTo.appendChild(toNode);

      const tdType = document.createElement("td");
      tdType.className = "type-label";
      tdType.textContent = tx.type;

      const tdAmt = document.createElement("td");
      tdAmt.className = "num mono";
      const amtWrap = document.createElement("span");
      amtWrap.className = "bar-cell";
      amtWrap.append(
        makeMiniBar((Number(tx.amount || 0) / maxAmt) * 100, tx.status === "BLOCKED" ? "fill-high" : (Number(tx.amount) >= 20000 ? "fill-amber" : "")),
        document.createTextNode(formatINR(tx.amount))
      );
      tdAmt.appendChild(amtWrap);

      const tdStatus = document.createElement("td");
      const b = document.createElement("span");
      b.className = "badge " + (tx.status === "BLOCKED" ? "badge-blocked" : "badge-completed");
      b.textContent = tx.status;
      tdStatus.appendChild(b);

      const tdScore = document.createElement("td");
      tdScore.className = "num mono " + (high ? "score-high" : score == null ? "muted-text" : "");
      if (score == null) {
        tdScore.textContent = "—";
      } else {
        const sWrap = document.createElement("span");
        sWrap.className = "bar-cell";
        sWrap.append(
          makeMiniBar(score * 100, high ? "fill-high" : mid ? "fill-amber" : "fill-low"),
          document.createTextNode(score.toFixed(2))
        );
        tdScore.appendChild(sWrap);
      }

      const rawMl = (state.modelScores || {})[tx.id];
      const tdModel = document.createElement("td");
      tdModel.className = "num mono " + (rawMl == null ? "muted-text" : "");
      if (rawMl == null) {
        tdModel.textContent = "—";
      } else {
        const mlNum = Number(rawMl);
        const mWrap = document.createElement("span");
        mWrap.className = "bar-cell";
        mWrap.append(
          makeMiniBar(mlNum * 100, mlNum >= 0.80 ? "fill-amber" : "fill-low"),
          document.createTextNode(mlNum.toFixed(2))
        );
        tdModel.appendChild(mWrap);
      }

      tr.append(tdId, tdTime, tdFrom, tdTo, tdType, tdAmt, tdStatus, tdScore, tdModel);
      tbody.appendChild(tr);
    }
  }

  function renderAllowlist() {
    const tbody = el("allowlist-body");
    tbody.replaceChildren();
    if (state.allowlist.length === 0) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 6;
      td.className = "muted-empty";
      td.textContent = "No verified accounts yet.";
      tr.appendChild(td);
      tbody.appendChild(tr);
      return;
    }
    for (const a of state.allowlist) {
      const tr = document.createElement("tr");
      [
        ["mono", `#${a.accountId}`],
        ["acct-name", a.name || `#${a.accountId}`],
        ["", a.reason],
        ["muted-text", a.addedBy],
        ["mono muted-text", formatTime(a.addedAt)],
      ].forEach(([cls, txt]) => {
        const td = document.createElement("td");
        td.className = cls;
        td.textContent = txt;
        tr.appendChild(td);
      });
      const tdAct = document.createElement("td");
      tdAct.className = "num";
      const rm = document.createElement("button");
      rm.type = "button";
      rm.className = "btn btn-release btn-reject";
      rm.textContent = "Remove";
      rm.addEventListener("click", () => removeAllowlist(a.accountId));
      tdAct.appendChild(rm);
      tr.appendChild(tdAct);
      tbody.appendChild(tr);
    }
  }

  function renderCounters() {
    const tbody = el("counters-body");
    tbody.replaceChildren();
    const list = state.counters.accounts || [];
    if (list.length === 0) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 7;
      td.className = "muted-empty";
      td.textContent = state.counters.redis === "UP" ? "No account activity in the last 24 hours." : "Redis is unavailable right now.";
      tr.appendChild(td);
      tbody.appendChild(tr);
      return;
    }
    const maxOut = Math.max(1, ...list.map((a) => Number(a.transfersOut || 0)));
    for (const a of list) {
      const tr = document.createElement("tr");
      const tdId = document.createElement("td");
      tdId.className = "mono";
      tdId.textContent = String(a.accountId);

      const tdName = document.createElement("td");
      tdName.appendChild(makeAcctChip(a.name || "Account", a.receivers >= 4 ? "chip-mule" : ""));

      const tdOut = document.createElement("td");
      tdOut.className = "num mono";
      const outWrap = document.createElement("span");
      outWrap.className = "bar-cell";
      outWrap.append(makeMiniBar((Number(a.transfersOut || 0) / maxOut) * 100, a.receivers >= 4 ? "fill-high" : ""), document.createTextNode(String(a.transfersOut)));
      tdOut.appendChild(outWrap);

      const tdRec = document.createElement("td");
      tdRec.className = "num mono " + (a.receivers >= 4 ? "score-high" : "");
      tdRec.textContent = String(a.receivers);

      const tdIn = document.createElement("td");
      tdIn.className = "num mono";
      tdIn.textContent = String(a.transfersIn);

      const tdPay = document.createElement("td");
      tdPay.className = "num mono muted-text";
      tdPay.textContent = String(a.payers);

      const tdVerify = document.createElement("td");
      tdVerify.className = "num";
      if (isVerified(a.accountId)) {
        tdVerify.appendChild(verifiedBadge());
      } else {
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = "btn btn-release";
        btn.textContent = "Verify";
        btn.addEventListener("click", () => startVerify(a.accountId));
        tdVerify.appendChild(btn);
      }

      tr.append(tdId, tdName, tdOut, tdRec, tdIn, tdPay, tdVerify);
      tbody.appendChild(tr);
    }
  }

  function renderAudit() {
    const tbody = el("audit-body");
    tbody.replaceChildren();
    if (state.auditLogs.length === 0) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 5;
      td.className = "muted-empty";
      td.textContent = "Nothing recorded yet.";
      tr.appendChild(td);
      tbody.appendChild(tr);
      return;
    }
    for (const e of state.auditLogs) {
      const tr = document.createElement("tr");
      [
        ["mono muted-text", `#${e.id}`],
        ["mono muted-text", formatTime(e.at)],
        ["acct-name", e.actor],
        ["type-label", e.action],
        ["", e.detail],
      ].forEach(([cls, txt]) => {
        const td = document.createElement("td");
        td.className = cls;
        td.textContent = txt;
        tr.appendChild(td);
      });
      tbody.appendChild(tr);
    }
  }

  function showServices(status) {
    state.modelScores = (status.model && status.model.scores) || {};
    const db = status.database || { accounts: 0, transactions: 0, cases: 0 };
    el("svc-db").textContent = `Connected · ${db.accounts} accounts · ${db.transactions} payments · ${db.cases} cases`;
    el("svc-db-dot").className = "dot dot-live";

    const redisState = (status.redis && status.redis.redis) || "DOWN";
    const rAccounts = (status.redis && status.redis.accounts) || [];
    state.counters = status.redis || { redis: redisState, accounts: [] };
    const busiest = [...rAccounts].sort((a, b) => b.transfersOut - a.transfersOut).slice(0, 2)
      .filter((a) => a.transfersOut > 0)
      .map((a) => `${a.name}: ${a.transfersOut}→${a.receivers}`);
    const rUp = redisState === "UP";
    el("svc-redis").textContent = rUp ? `UP · ${busiest.length ? busiest.join(" · ") : "no payments yet"}` : "Down, cases are still caught";
    el("svc-redis-dot").className = "dot " + (rUp ? "dot-live" : "dot-err");
    el("redis-dot").className = "dot " + (rUp ? "dot-live" : "dot-err");
    el("redis-label").textContent = `Redis: ${redisState}`;

    const mUp = Boolean(status.model && status.model.up);
    const scoredCount = Object.keys(state.modelScores).length;
    el("svc-model").textContent = mUp ? `UP · ${scoredCount} payments scored` : "Offline, cases are still caught";
    el("svc-model-dot").className = "dot " + (mUp ? "dot-live" : "dot-idle");
  }

  async function refreshSelectedCase() {
    if (state.selectedCaseId == null) {
      state.selectedCase = null;
      renderCaseDetail();
      return;
    }
    if (state.selectedCaseId < 0) {
      state.selectedCase = state.cases.find((c) => c.id === state.selectedCaseId) || null;
      renderCaseDetail();
      return;
    }
    try {
      state.selectedCase = await apiFetch(`/api/cases/${state.selectedCaseId}`);
      renderCaseDetail();
    } catch (err) {
      if (err.status !== 401) {
        state.selectedCase = null;
        renderCaseDetail();
      }
    }
  }

  function clearView() {
    state.afterId = 0;
    state.transactions = [];
    state.txById.clear();
    state.cases = [];
    state.newestCaseId = 0;
    state.newestShadowId = 0;
    state.selectedCaseId = null;
    state.selectedCase = null;
    state.autoSwitchedCaseId = null;
    state.viewMode = "all";
    state.accountFilter = "all";
    state.layoutSig = "";
    state.freshTxIds.clear();
    syncViewToggle();
    el("case-report-text").classList.add("hidden");
    el("case-report-text").textContent = "";
    renderCasesList();
    renderCaseDetail();
    renderKpis();
    renderFeed();
    renderGraph();
  }

  async function pollOnce() {
    if (state.polling) return;
    state.polling = true;
    if (!state.hasLoadedOnce) renderFeed();
    setConsoleLoading(true);
    try {
      const [newTxs, cases, status, modeRes, allowlist, audit, shadows] = await Promise.all([
        apiFetch(`/api/transactions?afterId=${state.afterId}`),
        apiFetch("/api/cases"),
        apiFetch("/api/status"),
        apiFetch("/api/mode").catch(() => null),
        apiFetch("/api/allowlist").catch(() => null),
        apiFetch("/api/audit").catch(() => null),
        apiFetch("/api/shadow").catch(() => []),
      ]);

      // Cross-tab reset sync (preserved from Atharva)
      if (state.resetAt && state.resetAt !== status.resetAt) {
        state.resetAt = status.resetAt;
        clearView();
        return;
      }
      state.resetAt = status.resetAt;
      showServices(status);

      if (modeRes && modeRes.mode) {
        state.rolloutMode = modeRes.mode;
        syncRolloutUI(false);
      }
      if (Array.isArray(allowlist)) state.allowlist = allowlist;
      if (Array.isArray(audit)) state.auditLogs = audit;

      let arrivedCount = 0;
      if (Array.isArray(newTxs) && newTxs.length > 0) {
        const exp = Date.now() + 1600;
        for (const tx of newTxs) {
          if (!state.txById.has(tx.id)) {
            state.txById.add(tx.id);
            state.transactions.push(tx);
            if (state.initialLoadDone) {
              state.freshTxIds.set(tx.id, exp);
              arrivedCount++;
            }
          }
          if (tx.id > state.afterId) state.afterId = tx.id;
        }
      }
      if (arrivedCount > 0) {
        markStreamActive(3200, `+${arrivedCount} LIVE`);
      }
      state.initialLoadDone = true;
      state.hasLoadedOnce = true;

      if (Array.isArray(cases)) {
        state.cases = [...shadows.map(shadowAsCase), ...cases];
        const newest = cases.reduce((max, c) => Math.max(max, c.id), 0);
        if (newest > (state.newestCaseId || 0)) state.selectedCaseId = newest;
        state.newestCaseId = newest;
        const newestShadow = shadows.reduce((max, s) => Math.max(max, s.transactionId), 0);
        if (newestShadow > state.newestShadowId) state.selectedCaseId = -newestShadow;
        state.newestShadowId = newestShadow;
        if (state.cases.length === 0) {
          state.selectedCaseId = null;
          state.selectedCase = null;
        } else if (state.selectedCaseId == null || !state.cases.some((c) => c.id === state.selectedCaseId)) {
          state.selectedCaseId = state.cases[0].id;
        }
        if (state.selectedCaseId != null && state.autoSwitchedCaseId !== state.selectedCaseId) {
          state.autoSwitchedCaseId = state.selectedCaseId;
          state.viewMode = "case";
          syncViewToggle();
        }
      }

      if (state.selectedCaseId != null) await refreshSelectedCase();
      else renderCaseDetail();

      renderCasesList();
      renderKpis();
      renderFeed();
      renderAllowlist();
      renderCounters();
      renderAudit();
      renderConsoleTabs();
      renderGraph();
      setPollStatus("live", "Live · 2s");
    } catch (err) {
      if (err.status !== 401) setPollStatus("err", "Backend offline");
    } finally {
      setConsoleLoading(false);
      state.polling = false;
    }
  }

  async function setRolloutMode(mode) {
    try {
      const res = await apiFetch("/api/mode", {
        method: "PUT",
        body: JSON.stringify({ mode }),
      });
      state.rolloutMode = res.mode;
      syncRolloutUI(true);
      showToast(`Mode set to ${res.mode}.`, "ok");
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    }
  }

  // from a row in Account activity: only the reason is left to type
  function startVerify(accountId) {
    state.consoleTab = "allowlist";
    renderConsoleTabs();
    el("allowlist-account").value = accountId;
    el("allowlist-reason").focus();
  }

  async function addAllowlist(e) {
    e.preventDefault();
    const accountId = Number(el("allowlist-account").value);
    const reason = el("allowlist-reason").value.trim();
    if (!accountId || !reason) return;
    const open = state.cases.find((c) => !c.shadow && c.status === "OPEN" && c.suspectAccountId === accountId);
    if (open) openVerifyModal(open, accountId, reason);
    else await verifyAccount(accountId, reason);
  }

  async function verifyAccount(accountId, reason) {
    setBtnLoading("btn-allowlist-add", true);
    try {
      state.allowlist = await apiFetch("/api/allowlist", {
        method: "POST",
        body: JSON.stringify({ accountId, reason }),
      });
      el("allowlist-account").value = "";
      el("allowlist-reason").value = "";
      renderAllowlist();
      renderConsoleTabs();
      showToast(`Account ${accountId} is now verified.`, "ok");
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    } finally {
      setBtnLoading("btn-allowlist-add", false);
    }
  }

  async function removeAllowlist(accountId) {
    try {
      await apiFetch(`/api/allowlist/${accountId}`, { method: "DELETE" });
      showToast(`Account ${accountId} is no longer verified.`, "ok");
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    }
  }

  function openReleaseModal(caseId, acc) {
    state.pendingModal = { kind: "release", caseId, accountId: acc.id, name: acc.name || `#${acc.id}` };
    const isSuspect = acc.role === "SUSPECT" && acc.status === "FROZEN";
    el("release-modal-title").textContent = isSuspect
      ? `Unfreeze & release ${state.pendingModal.name}?`
      : `Release hold on ${state.pendingModal.name}?`;
    el("release-modal-summary").textContent = isSuspect
      ? `Lifts the ${formatINR(acc.heldAmount)} hold and restores ${state.pendingModal.name} to ACTIVE (if not suspect in another open case).`
      : `Releases the ${formatINR(acc.heldAmount)} partial hold on ${state.pendingModal.name} (${acc.role}) in Case #${caseNo(caseId)}.`;
    el("release-confirm").textContent = "Confirm Release";
    el("release-modal").classList.remove("hidden");
  }

  function openDismissModal(caseId) {
    state.pendingModal = { kind: "dismiss", caseId };
    el("release-modal-title").textContent = `Dismiss Case #${caseNo(caseId)} as false alarm?`;
    el("release-modal-summary").textContent = `Releases every account in case #${caseNo(caseId)} and closes the case.`;
    el("release-confirm").textContent = "Release all";
    el("release-modal").classList.remove("hidden");
  }

  function openVerifyModal(c, accountId, reason) {
    state.pendingModal = { kind: "verify", accountId, reason };
    el("release-modal-title").textContent = `Verify ${c.suspectName}, the suspect in ${caseName(c)}?`;
    el("release-modal-summary").textContent = `A verified account is trusted, so this also closes ${caseName(c)} as a false alarm and releases all ${formatINR(c.heldAmount)} held in it.`;
    el("release-confirm").textContent = "Verify and release";
    el("release-modal").classList.remove("hidden");
  }

  function closeReleaseModal() {
    state.pendingModal = null;
    el("release-modal").classList.add("hidden");
  }

  async function confirmModal() {
    if (!state.pendingModal) return;
    const action = state.pendingModal;
    if (action.kind === "verify") {
      closeReleaseModal();
      await verifyAccount(action.accountId, action.reason);
      return;
    }
    setBtnLoading("release-confirm", true);
    try {
      if (action.kind === "dismiss") {
        state.selectedCase = await apiFetch(`/api/cases/${action.caseId}/dismiss`, { method: "POST" });
        showToast(`Case #${caseNo(action.caseId)} closed, all accounts released.`, "ok");
      } else {
        state.selectedCase = await apiFetch(`/api/cases/${action.caseId}/release`, {
          method: "POST",
          body: JSON.stringify({ accountId: action.accountId }),
        });
        showToast(`Released hold on ${action.name}.`, "ok");
      }
      closeReleaseModal();
      renderCaseDetail();
      renderKpis();
      renderGraph();
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    } finally {
      setBtnLoading("release-confirm", false);
    }
  }

  async function handleStart() {
    setBtnLoading("btn-start", true);
    try {
      await apiFetch("/api/simulator/start", { method: "POST" });
      markStreamActive(6000, "PAYMENTS RUNNING");
      // otherwise a selected case hides the new payments
      state.viewMode = "all";
      syncViewToggle();
      renderGraph();
      showToast("Normal payments started. They run for 25 minutes, or until you press Reset.", "ok");
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    } finally {
      setBtnLoading("btn-start", false);
    }
  }

  async function handleScam() {
    setBtnLoading("btn-scam", true);
    try {
      await apiFetch("/api/simulator/scam", { method: "POST" });
      markStreamActive(10000, "TRACING SCAM");
      showToast("A scam is running. Watch the graph.", "ok");
      setTimeout(pollOnce, 350);
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    } finally {
      setBtnLoading("btn-scam", false);
    }
  }

  /** Says whose data is on the dashboard: our sample data or an uploaded file. */
  // each user has a block of 10000 numbers, so everyone's first case is case 1
  function caseNo(id) {
    return id % 10000;
  }

  function caseName(c) {
    return c.shadow ? `Shadow alert ${c.number}` : `Case #${caseNo(c.id)}`;
  }

  function isFrozen(acc) {
    return acc.status === "FROZEN" || acc.status === "WOULD FREEZE";
  }

  // the same shape as a case, so it is drawn the same way; the minus sign keeps its id apart
  function shadowAsCase(s, index, all) {
    return {
      ...s,
      shadow: true,
      id: -s.transactionId,
      number: all.length - index,
      status: "NOTHING HELD",
      heldAmount: s.wouldHold,
      accounts: s.accounts.map((a) => ({
        ...a, heldAmount: a.wouldHold, status: a.role === "SUSPECT" ? "WOULD FREEZE" : "ACTIVE",
      })),
    };
  }

  function renderSource() {
    if (!state.hasLoadedOnce) return;
    // accounts from an uploaded file are numbered from 1000 in each user's block of 10000
    const uploaded = state.transactions.some((t) => t.from % 10000 >= 1000);
    const source = uploaded ? "SHOWING: YOUR UPLOADED FILE" : "SHOWING: SAMPLE DATA";
    if (el("data-source").textContent === source) return;
    el("data-source").textContent = source;
    el("page-lead").textContent = uploaded
      ? "These are the payments from your file. MuleTrace froze the suspects it found and held only the scam amount in the other accounts."
      : "Watch made-up payments as they happen. When an account passes on scam money, MuleTrace freezes it and holds only the scam amount in the other accounts.";
    // sample payments must not mix with the uploaded ones
    el("btn-start").classList.toggle("hidden", uploaded);
    el("btn-scam").classList.toggle("hidden", uploaded);
    el("btn-reset").textContent = uploaded ? "Back to sample data" : "Reset";
  }

  async function handleReset() {
    setBtnLoading("btn-reset", true);
    try {
      await apiFetch("/api/simulator/reset", { method: "POST" });
      clearView();
      state.rolloutMode = "AUTO_HOLD";
      syncRolloutUI(false);
      showToast("Back to the sample data, in Auto hold mode.", "ok");
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    } finally {
      setBtnLoading("btn-reset", false);
    }
  }

  async function handleReport() {
    if (!state.selectedCaseId) return;
    setBtnLoading("btn-report", true);
    try {
      const res = await apiFetch(`/api/cases/${state.selectedCaseId}/report`, { method: "POST" });
      const reportEl = el("case-report-text");
      reportEl.textContent = (res && res.report) || "Empty report returned.";
      reportEl.classList.remove("hidden");
      showToast("Case report generated.", "ok");
    } catch (err) {
      if (err.status !== 401) showToast(err.message || "Report endpoint unavailable.", "error");
    } finally {
      setBtnLoading("btn-report", false);
    }
  }

  function wireControls() {
    el("btn-start").addEventListener("click", handleStart);
    el("btn-scam").addEventListener("click", handleScam);
    el("btn-reset").addEventListener("click", handleReset);
    el("btn-report").addEventListener("click", handleReport);
    el("btn-dismiss").addEventListener("click", () => {
      if (state.selectedCaseId != null) openDismissModal(state.selectedCaseId);
    });
    el("allowlist-form").addEventListener("submit", addAllowlist);

    document.querySelectorAll("[data-mode]").forEach((btn) => {
      btn.addEventListener("click", () => setRolloutMode(btn.dataset.mode));
    });
    const modePopup = el("mode-popup");
    if (modePopup) {
      modePopup.addEventListener("click", () => {
        clearTimeout(state.modePopupTimer);
        modePopup.classList.add("hidden");
      });
    }

    el("btn-view-all").addEventListener("click", () => { state.viewMode = "all"; syncViewToggle(); renderGraph(); });
    el("btn-view-case").addEventListener("click", () => { state.viewMode = "case"; syncViewToggle(); renderGraph(); });
    el("btn-fit").addEventListener("click", () => { if (state.cy) state.cy.fit(undefined, 40); });

    document.querySelectorAll("#account-filters .filter-tab").forEach((tab) => {
      tab.addEventListener("click", () => {
        state.accountFilter = tab.dataset.filter || "all";
        renderCaseDetail();
      });
    });

    document.querySelectorAll(".console-tabs .filter-tab").forEach((tab) => {
      tab.addEventListener("click", () => {
        state.consoleTab = tab.dataset.tab || "transfers";
        renderConsoleTabs();
      });
    });

    el("release-cancel").addEventListener("click", closeReleaseModal);
    el("release-modal-close").addEventListener("click", closeReleaseModal);
    el("release-confirm").addEventListener("click", confirmModal);
    el("release-modal").addEventListener("click", (e) => {
      if (e.target.id === "release-modal") closeReleaseModal();
    });
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && !el("release-modal").classList.contains("hidden")) closeReleaseModal();
    });
  }

  function initCursorEffects() {
    const layer = el("cursor-bg");
    if (!layer || !hasFinePointer() || prefersReducedMotion()) return;

    let targetX = window.innerWidth * 0.5;
    let targetY = window.innerHeight * 0.3;
    let curX = targetX;
    let curY = targetY;
    let active = false;
    let rafId = null;

    const tick = () => {
      curX += (targetX - curX) * 0.12;
      curY += (targetY - curY) * 0.12;
      const nx = (curX / Math.max(window.innerWidth, 1)) - 0.5;
      const ny = (curY / Math.max(window.innerHeight, 1)) - 0.5;
      layer.style.setProperty("--cursor-x", `${curX.toFixed(1)}px`);
      layer.style.setProperty("--cursor-y", `${curY.toFixed(1)}px`);
      layer.style.setProperty("--drift-x", `${(-nx * 12).toFixed(2)}px`);
      layer.style.setProperty("--drift-y", `${(-ny * 12).toFixed(2)}px`);

      if (Math.abs(targetX - curX) > 0.25 || Math.abs(targetY - curY) > 0.25) {
        rafId = requestAnimationFrame(tick);
      } else {
        rafId = null;
      }
    };

    const schedule = () => {
      if (!rafId) rafId = requestAnimationFrame(tick);
    };

    const handlePointerMove = (e) => {
      if (typeof e.clientX !== "number" || typeof e.clientY !== "number") return;
      targetX = e.clientX;
      targetY = e.clientY;
      if (!active) {
        active = true;
        layer.style.setProperty("--spot-alpha", "1");
      }
      schedule();

      const panel = e.target && e.target.closest ? e.target.closest(".panel") : null;
      if (panel) {
        const rect = panel.getBoundingClientRect();
        panel.style.setProperty("--panel-x", `${(e.clientX - rect.left).toFixed(1)}px`);
        panel.style.setProperty("--panel-y", `${(e.clientY - rect.top).toFixed(1)}px`);
      }
    };

    window.addEventListener("pointermove", handlePointerMove, { passive: true });
    window.addEventListener("mousemove", handlePointerMove, { passive: true });

    document.addEventListener("pointerleave", () => {
      active = false;
      layer.style.setProperty("--spot-alpha", "0.35");
    });
  }

  document.addEventListener("DOMContentLoaded", () => {
    initCursorEffects();
    initGraph();
    wireControls();
    syncViewToggle();
    syncRolloutUI(false);
    pollOnce();
    // a hidden tab asks for nothing, and catches up as soon as it is opened again
    setInterval(() => document.hidden || pollOnce(), POLL_MS);
    document.addEventListener("visibilitychange", () => document.hidden || pollOnce());
  });
})();
