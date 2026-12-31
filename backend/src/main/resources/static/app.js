/* MuleTrace Dashboard — Warm White & Beige Editorial Ledger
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
    unscored: new Map(), // payment id -> polls left to wait for its rule score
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
    reportCache: new Map(), // caseId -> dossier snapshot
    activeReport: null, // dossier currently shown in #report-modal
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
    const at = new Date(iso);
    // the server sends UTC; India's time is shown wherever the browser is
    return Number.isNaN(at.getTime()) ? String(iso)
      : at.toLocaleTimeString("en-GB", { timeZone: "Asia/Kolkata", hour12: false });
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
    const exportAllBtn = el("btn-export-all");
    if (exportAllBtn) exportAllBtn.classList.toggle("hidden", state.cases.length === 0);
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
    // Shadow alerts can generate an observation-only report; only dismiss/release require a real OPEN case
    el("btn-dismiss").classList.toggle("hidden", Boolean(c.shadow) || c.status !== "OPEN");
    const badge = el("case-status-badge");
    badge.textContent = c.status;
    badge.className = "badge " + (c.shadow ? "badge-shadow_alert" : c.status === "CLOSED" ? "badge-closed" : "badge-open");
    renderReportPreview(c);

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
    state.unscored.clear();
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
    state.reportCache.clear();
    closeReportModal();
    el("case-report-preview").classList.add("hidden");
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
            if (tx.type === "TRANSFER" && tx.status === "COMPLETED" && tx.riskScore == null) state.unscored.set(tx.id, 3);
          } else if (state.unscored.has(tx.id)) {
            // it was read in the moment between being saved and being scored
            const left = state.unscored.get(tx.id) - 1;
            if (tx.riskScore != null || left === 0) state.unscored.delete(tx.id);
            else state.unscored.set(tx.id, left);
            state.transactions[state.transactions.findIndex((t) => t.id === tx.id)] = tx;
          }
        }
        // read on from the first payment that still waits for its score
        state.afterId = Math.min(state.transactions.reduce((max, t) => Math.max(max, t.id), 0),
          ...[...state.unscored.keys()].map((id) => id - 1));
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
      state.reportCache.delete(action.caseId);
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

  function csvField(value) {
    const text = String(value == null ? "" : value);
    const safe = /^[=+\-@\t\r]/.test(text) ? "'" + text : text;
    return `"${safe.replaceAll('"', '""')}"`;
  }

  function plainAmount(value) {
    const num = Number(value ?? 0);
    return Number.isFinite(num) ? num.toFixed(2) : "0.00";
  }

  function makeEl(tag, text, cls) {
    const node = document.createElement(tag);
    if (text !== undefined) node.textContent = String(text);
    if (cls) node.className = cls;
    return node;
  }

  function downloadFile(name, text, mime) {
    downloadBlob(name, new Blob([text], { type: `${mime};charset=utf-8` }));
  }

  function downloadBlob(name, blob) {
    const link = document.createElement("a");
    const url = URL.createObjectURL(blob);
    link.href = url;
    link.download = name;
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1500);
  }

  /* Pure-JS PDF 1.4 writer (zero external libs, CSP-safe, offline-ready, Warm White & Beige styling) */
  function pdfText(raw) {
    return String(raw == null ? "" : raw)
      .replaceAll("\u20B9", "INR ")
      .replaceAll("\u2713", "[OK] ")
      .replaceAll("\u26A0", "[!] ")
      .replaceAll("\u2192", "->")
      .replaceAll("\u2265", ">=")
      .replaceAll("\u2264", "<=")
      .replaceAll("\u00B7", " - ")
      .replaceAll("\u2014", " - ")
      .replaceAll("\u2013", "-")
      .replaceAll("\u2018", "'")
      .replaceAll("\u2019", "'")
      .replaceAll("\u201C", '"')
      .replaceAll("\u201D", '"')
      .replace(/[^\x20-\x7E]/g, " ")
      .replace(/\s+/g, " ")
      .trim();
  }

  function pdfPreserveLines(raw) {
    return String(raw == null ? "" : raw)
      .split(/\r?\n/)
      .map((line) => line
        .replaceAll("\u20B9", "INR ")
        .replaceAll("\u2713", "[OK] ")
        .replaceAll("\u26A0", "[!] ")
        .replaceAll("\u2192", "->")
        .replaceAll("\u2265", ">=")
        .replaceAll("\u2264", "<=")
        .replaceAll("\u00B7", " - ")
        .replaceAll("\u2014", " - ")
        .replaceAll("\u2013", "-")
        .replaceAll("\u2018", "'")
        .replaceAll("\u2019", "'")
        .replaceAll("\u201C", '"')
        .replaceAll("\u201D", '"')
        .replace(/[^\x20-\x7E]/g, " "));
  }

  function pdfEsc(str) {
    return String(str).replace(/\\/g, "\\\\").replace(/\(/g, "\\(").replace(/\)/g, "\\)");
  }

  function pdfHexRgb(hex) {
    const clean = hex.replace("#", "");
    const r = parseInt(clean.slice(0, 2), 16) / 255;
    const g = parseInt(clean.slice(2, 4), 16) / 255;
    const b = parseInt(clean.slice(4, 6), 16) / 255;
    return `${r.toFixed(3)} ${g.toFixed(3)} ${b.toFixed(3)}`;
  }

  function approxChars(widthPt, fontSize, isMono = false) {
    const factor = isMono ? 0.60 : 0.51;
    return Math.max(4, Math.floor(widthPt / (fontSize * factor)));
  }

  function wrapLines(text, maxChars) {
    const src = pdfText(text);
    if (!src) return [""];
    const words = src.split(" ");
    const lines = [];
    let cur = "";
    for (const w of words) {
      if (!cur) {
        if (w.length <= maxChars) cur = w;
        else {
          for (let i = 0; i < w.length; i += maxChars) lines.push(w.slice(i, i + maxChars));
          cur = lines.pop() || "";
        }
      } else if (cur.length + 1 + w.length <= maxChars) {
        cur += " " + w;
      } else {
        lines.push(cur);
        if (w.length <= maxChars) cur = w;
        else {
          for (let i = 0; i < w.length; i += maxChars) lines.push(w.slice(i, i + maxChars));
          cur = lines.pop() || "";
        }
      }
    }
    if (cur) lines.push(cur);
    return lines;
  }

  function pngDataUrlToJpegBytes(dataUrl) {
    return new Promise((resolve) => {
      if (!dataUrl) { resolve(null); return; }
      const img = new Image();
      img.onload = () => {
        try {
          const maxDim = 1400;
          let w = img.naturalWidth || img.width;
          let h = img.naturalHeight || img.height;
          if (!w || !h) { resolve(null); return; }
          if (w > maxDim || h > maxDim) {
            const scale = Math.min(maxDim / w, maxDim / h);
            w = Math.round(w * scale);
            h = Math.round(h * scale);
          }
          const canvas = document.createElement("canvas");
          canvas.width = w;
          canvas.height = h;
          const ctx = canvas.getContext("2d");
          ctx.fillStyle = "#FFFFFF";
          ctx.fillRect(0, 0, w, h);
          ctx.drawImage(img, 0, 0, w, h);
          const jpgUrl = canvas.toDataURL("image/jpeg", 0.88);
          const b64 = jpgUrl.split(",")[1];
          const bin = atob(b64);
          const bytes = new Uint8Array(bin.length);
          for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
          resolve({ bytes, width: w, height: h });
        } catch {
          resolve(null);
        }
      };
      img.onerror = () => resolve(null);
      img.src = dataUrl;
    });
  }

  function assemblePdfBytes(pageStreams, jpgImg, info) {
    const encoder = new TextEncoder();
    const chunks = [];
    let offset = 0;
    const xref = [0]; // index 0 unused

    const pushBytes = (u8) => { chunks.push(u8); offset += u8.length; };
    const pushStr = (s) => pushBytes(encoder.encode(s));
    const startObj = (id) => { xref[id] = offset; pushStr(`${id} 0 obj\n`); };
    const endObj = () => pushStr("endobj\n");

    // Header + binary marker
    pushBytes(new Uint8Array([0x25, 0x50, 0x44, 0x46, 0x2D, 0x31, 0x2E, 0x34, 0x0A, 0x25, 0xE2, 0xE3, 0xCF, 0xD3, 0x0A]));

    let nextId = 1;
    const catalogId = nextId++;
    const pagesId = nextId++;
    const fHelvId = nextId++;
    const fBoldId = nextId++;
    const fMonoId = nextId++;
    const infoId = nextId++;
    const imgId = jpgImg ? nextId++ : null;
    const pageIds = [];
    const contentIds = [];
    for (let i = 0; i < pageStreams.length; i++) {
      pageIds.push(nextId++);
      contentIds.push(nextId++);
    }

    startObj(catalogId);
    pushStr(`<< /Type /Catalog /Pages ${pagesId} 0 R >>\n`);
    endObj();

    startObj(pagesId);
    pushStr(`<< /Type /Pages /Kids [${pageIds.map((id) => `${id} 0 R`).join(" ")}] /Count ${pageIds.length} >>\n`);
    endObj();

    startObj(fHelvId);
    pushStr("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>\n");
    endObj();

    startObj(fBoldId);
    pushStr("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>\n");
    endObj();

    startObj(fMonoId);
    pushStr("<< /Type /Font /Subtype /Type1 /BaseFont /Courier /Encoding /WinAnsiEncoding >>\n");
    endObj();

    startObj(infoId);
    pushStr(`<< /Title (${pdfEsc(pdfText(info.title))}) /Author (MuleTrace) /Subject (${pdfEsc(pdfText(info.subject))}) /Creator (MuleTrace Forensic Ledger) >>\n`);
    endObj();

    if (jpgImg) {
      startObj(imgId);
      pushStr(`<< /Type /XObject /Subtype /Image /Width ${jpgImg.width} /Height ${jpgImg.height} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpgImg.bytes.length} >>\nstream\n`);
      pushBytes(jpgImg.bytes);
      pushStr("\nendstream\n");
      endObj();
    }

    const xObjPart = jpgImg ? ` /XObject << /Im1 ${imgId} 0 R >>` : "";
    for (let i = 0; i < pageStreams.length; i++) {
      startObj(pageIds[i]);
      pushStr(`<< /Type /Page /Parent ${pagesId} 0 R /MediaBox [0 0 595.28 841.89] /Resources << /Font << /F1 ${fHelvId} 0 R /F2 ${fBoldId} 0 R /F3 ${fMonoId} 0 R >>${xObjPart} >> /Contents ${contentIds[i]} 0 R >>\n`);
      endObj();

      const streamBytes = encoder.encode(pageStreams[i]);
      startObj(contentIds[i]);
      pushStr(`<< /Length ${streamBytes.length} >>\nstream\n`);
      pushBytes(streamBytes);
      pushStr("\nendstream\n");
      endObj();
    }

    const xrefOffset = offset;
    const totalObjs = nextId;
    pushStr(`xref\n0 ${totalObjs}\n`);
    pushStr("0000000000 65535 f \n");
    for (let id = 1; id < totalObjs; id++) {
      pushStr(`${String(xref[id]).padStart(10, "0")} 00000 n \n`);
    }
    pushStr(`trailer\n<< /Size ${totalObjs} /Root ${catalogId} 0 R /Info ${infoId} 0 R >>\nstartxref\n${xrefOffset}\n%%EOF\n`);

    const totalLen = chunks.reduce((s, c) => s + c.length, 0);
    const out = new Uint8Array(totalLen);
    let pos = 0;
    for (const c of chunks) { out.set(c, pos); pos += c.length; }
    return new Blob([out], { type: "application/pdf" });
  }

  async function buildDossierPdfBlob(d) {
    const PW = 595.28;
    const PH = 841.89;
    const M = 36;
    const CW = PW - M * 2;
    const BOTTOM = 48;

    const jpgImg = d.graph && d.graph.dataUrl ? await pngDataUrlToJpegBytes(d.graph.dataUrl) : null;
    const pages = [];
    let ops = [];
    let y = PH - M;

    const rectFill = (x, topY, w, h, hex) => {
      ops.push(`${pdfHexRgb(hex)} rg ${x.toFixed(2)} ${(topY - h).toFixed(2)} ${w.toFixed(2)} ${h.toFixed(2)} re f`);
    };
    const rectStroke = (x, topY, w, h, hex, lw = 0.6) => {
      ops.push(`${lw.toFixed(2)} w ${pdfHexRgb(hex)} RG ${x.toFixed(2)} ${(topY - h).toFixed(2)} ${w.toFixed(2)} ${h.toFixed(2)} re S`);
    };
    const lineDraw = (x1, y1, x2, y2, hex, lw = 0.6) => {
      ops.push(`${lw.toFixed(2)} w ${pdfHexRgb(hex)} RG ${x1.toFixed(2)} ${y1.toFixed(2)} m ${x2.toFixed(2)} ${y2.toFixed(2)} l S`);
    };
    const txt = (font, size, x, baselineY, hex, raw) => {
      ops.push(`BT /${font} ${size.toFixed(2)} Tf ${pdfHexRgb(hex)} rg 1 0 0 1 ${x.toFixed(2)} ${baselineY.toFixed(2)} Tm (${pdfEsc(raw)}) Tj ET`);
    };
    const newPage = () => {
      if (ops.length > 0) pages.push(ops.join("\n"));
      ops = [];
      y = PH - M;
    };
    const ensure = (needed) => {
      if (y - needed < BOTTOM) newPage();
    };
    const sectionHeading = (label) => {
      ensure(34);
      txt("F2", 11.5, M, y - 12, "#3E2723", pdfText(label));
      lineDraw(M, y - 17, M + CW, y - 17, "#DED4C3", 0.8);
      y -= 25;
    };

    const drawTable = (headers, widths, rows, aligns = []) => {
      const fSize = 7.4;
      const lineH = 9.8;
      const padX = 5;
      const padY = 4;
      const colX = [];
      let cx = M;
      for (const w of widths) { colX.push(cx); cx += w; }

      const drawHeader = () => {
        ensure(22);
        rectFill(M, y, CW, 17, "#F2ECE1");
        rectStroke(M, y, CW, 17, "#C9BCAA", 0.5);
        headers.forEach((h, i) => {
          const text = pdfText(h).toUpperCase();
          const tx = aligns[i] === "r" ? colX[i] + widths[i] - padX - text.length * fSize * 0.53 : colX[i] + padX;
          txt("F2", 6.6, Math.max(colX[i] + 2, tx), y - 11.2, "#575049", text);
        });
        y -= 17;
      };

      drawHeader();
      rows.forEach((row, rIdx) => {
        const wrappedCells = row.map((cell, i) => wrapLines(cell, approxChars(widths[i] - padX * 2, fSize)));
        const maxLines = Math.max(1, ...wrappedCells.map((arr) => arr.length));
        const rowH = maxLines * lineH + padY * 2;
        if (y - rowH < BOTTOM) {
          newPage();
          drawHeader();
        }
        if (rIdx % 2 === 1) rectFill(M, y, CW, rowH, "#FAF7F2");
        rectStroke(M, y, CW, rowH, "#DED4C3", 0.4);
        wrappedCells.forEach((lines, i) => {
          lines.forEach((ln, li) => {
            const tx = aligns[i] === "r" ? colX[i] + widths[i] - padX - ln.length * fSize * 0.51 : colX[i] + padX;
            txt("F1", fSize, Math.max(colX[i] + 2, tx), y - padY - 7 - li * lineH, "#1C1917", ln);
          });
        });
        y -= rowH;
      });
      y -= 12;
    };

    // Page 1 Header Band (Warm White & Beige + Espresso #3E2723 brand mark)
    rectFill(M, y, CW, 68, "#F2ECE1");
    rectStroke(M, y, CW, 68, "#C9BCAA", 0.7);
    rectFill(M, y - 66, CW, 2, "#3E2723");
    rectFill(M + 14, y - 14, 24, 24, "#3E2723");
    txt("F2", 14, M + 20, y - 31, "#FFFDF9", "M");
    txt("F2", 8, M + 46, y - 22, "#92400E", pdfText(d.eyebrow));
    txt("F2", 16.5, M + 46, y - 40, "#3E2723", pdfText(d.title));
    const subLine = wrapLines(d.subtitle, approxChars(CW - 60, 7.6))[0] || "";
    txt("F1", 7.6, M + 46, y - 55, "#575049", subLine);
    y -= 78;

    // Notice Box
    const noticeLines = wrapLines(d.notice, approxChars(CW - 22, 7.8));
    const noticeH = noticeLines.length * 10.5 + 12;
    rectFill(M, y, CW, noticeH, "#FAF7F2");
    rectStroke(M, y, CW, noticeH, "#DED4C3", 0.5);
    rectFill(M, y, 3, noticeH, "#3E2723");
    noticeLines.forEach((ln, idx) => txt("F1", 7.8, M + 12, y - 13 - idx * 10.5, "#575049", ln));
    y -= noticeH + 10;

    // 4-Column KPI Strip
    const kW = CW / 4;
    const kH = 54;
    const toneColors = { "kpi-tone-safe": "#067647", "kpi-tone-brand": "#B45309", "kpi-tone-danger": "#B42318", "kpi-tone-brown": "#3E2723" };
    const valColors = { "kpi-tone-safe": "#067647", "kpi-tone-danger": "#B42318" };
    d.kpis.forEach((k, i) => {
      const kx = M + i * kW;
      rectFill(kx, y, kW, kH, "#FFFFFF");
      rectStroke(kx, y, kW, kH, "#C9BCAA", 0.5);
      rectFill(kx, y, kW, 3, toneColors[k.tone] || "#3E2723");
      txt("F2", 6.5, kx + 9, y - 15, "#7A7065", pdfText(k.label).toUpperCase().slice(0, 24));
      txt("F2", 14, kx + 9, y - 34, valColors[k.tone] || "#1C1917", pdfText(k.value));
      txt("F1", 6.8, kx + 9, y - 46, "#575049", pdfText(k.sub).slice(0, 28));
    });
    y -= kH + 10;

    // Conservation Check Banner
    const checkBg = d.check.tone === "is-ok" ? "#ECFDF3" : d.check.tone === "is-released" ? "#FFFBEB" : "#FEF2F2";
    const checkFg = d.check.tone === "is-ok" ? "#067647" : d.check.tone === "is-released" ? "#92400E" : "#B42318";
    const checkLines = wrapLines(d.check.text, approxChars(CW - 20, 8, true));
    const checkH = checkLines.length * 11 + 11;
    rectFill(M, y, CW, checkH, checkBg);
    rectStroke(M, y, CW, checkH, checkFg, 0.6);
    checkLines.forEach((ln, idx) => txt("F3", 7.6, M + 10, y - 12.5 - idx * 11, checkFg, ln));
    y -= checkH + 14;

    // Payment Graph Snapshot (embedded JPEG)
    if (jpgImg) {
      const maxImgW = CW - 16;
      const maxImgH = 225;
      const scale = Math.min(maxImgW / jpgImg.width, maxImgH / jpgImg.height, 1);
      const drawW = jpgImg.width * scale;
      const drawH = jpgImg.height * scale;
      const boxH = drawH + 28;
      ensure(boxH + 28);
      sectionHeading("Payment Graph Snapshot");
      rectFill(M, y, CW, boxH, "#FFFFFF");
      rectStroke(M, y, CW, boxH, "#DED4C3", 0.6);
      const imgX = M + (CW - drawW) / 2;
      const imgY = y - 8 - drawH;
      ops.push(`q ${drawW.toFixed(2)} 0 0 ${drawH.toFixed(2)} ${imgX.toFixed(2)} ${imgY.toFixed(2)} cm /Im1 Do Q`);
      txt("F1", 7.0, M + 10, y - boxH + 7, "#7A7065", pdfText(d.graph.caption).slice(0, 110));
      y -= boxH + 12;
    }

    // All Cases Summary Table
    if (d.summaryCases) {
      sectionHeading("Cases & Shadow Alerts Breakdown");
      if (d.summaryCases.length === 0) {
        txt("F1", 8.2, M, y - 8, "#575049", "No cases or shadow alerts recorded yet.");
        y -= 18;
      } else {
        drawTable(
          ["Case", "Suspect", "Status", "Risk", "Scam (INR)", "Held / Would hold", "Lost (INR)"],
          [90, 88, 72, 38, 78, 84, 73.28],
          d.summaryCases.map((sc) => [
            sc.name,
            sc.suspect,
            sc.status,
            sc.riskScore.toFixed(2),
            plainAmount(sc.sourceAmount),
            sc.shadow ? `would hold ${plainAmount(sc.heldAmount)}` : plainAmount(sc.heldAmount),
            plainAmount(sc.withdrawnAmount),
          ]),
          ["l", "l", "l", "r", "r", "r", "r"],
        );
      }
    }

    // Why Flagged & Rule vs ML Transparency
    if (d.reasons && d.reasons.length > 0) {
      sectionHeading("Why It Was Flagged & Detection Transparency");
      for (const r of d.reasons) {
        const rLines = wrapLines("- " + r, approxChars(CW - 12, 8.2));
        ensure(rLines.length * 11 + 4);
        rLines.forEach((ln, idx) => txt("F1", 8.2, M + 4, y - 9 - idx * 11, "#1C1917", ln));
        y -= rLines.length * 11 + 3;
      }
      if (d.detectionCompare) {
        y -= 4;
        const bW = (CW - 10) / 2;
        const ruleNoteLines = wrapLines(d.detectionCompare.ruleNote, approxChars(bW - 18, 7.2));
        const mlNoteLines = wrapLines(d.detectionCompare.mlNote, approxChars(bW - 18, 7.2));
        const bH = Math.max(ruleNoteLines.length, mlNoteLines.length) * 9.8 + 34;
        ensure(bH + 10);
        const drawCompare = (bx, eyebrow, val, noteLines) => {
          rectFill(bx, y, bW, bH, "#FAF7F2");
          rectStroke(bx, y, bW, bH, "#DED4C3", 0.5);
          txt("F2", 6.4, bx + 9, y - 12, "#7A7065", eyebrow);
          txt("F3", 9.0, bx + 9, y - 24, "#3E2723", pdfText(val));
          noteLines.forEach((ln, i) => txt("F1", 7.2, bx + 9, y - 35 - i * 9.8, "#575049", ln));
        };
        drawCompare(M, "RULE DECISION (DECIDES FREEZE)", d.detectionCompare.ruleValue, ruleNoteLines);
        drawCompare(M + bW + 10, "ML MODEL SCORE (LOGGED ONLY)", d.detectionCompare.mlValue, mlNoteLines);
        y -= bH + 14;
      }
    }

    // Accounts Table
    if (d.accounts && d.accounts.length > 0) {
      sectionHeading(`Accounts on the Trail (${d.accounts.length})`);
      drawTable(
        ["Account", "Role", "Status", d.shadow ? "Would hold" : "Held (INR)", "Recommended action"],
        [135, 58, 72, 74, 184.28],
        d.accounts.map((a) => [
          `${a.name} (A/C ${a.id})${a.verified ? " [Verified]" : ""}`,
          a.role,
          a.status,
          plainAmount(a.heldAmount),
          a.action,
        ]),
        ["l", "l", "l", "r", "l"],
      );
    }

    // Chronological Money Trail Table
    if (d.transfers && d.transfers.length > 0) {
      sectionHeading(`Chronological Money Trail (${d.transfers.length} payments)`);
      drawTable(
        ["Tx", "Time (IST)", "From", "To", "Type", "Amount", "Status", "Rule", "ML"],
        [34, 52, 85, 85, 58, 64, 65.28, 40, 40],
        d.transfers.map((t) => [
          `#${t.id}`,
          formatTime(t.at),
          `${t.fromName} (#${t.from})`,
          t.to == null ? "CASH OUT" : `${t.toName} (#${t.to})`,
          t.type,
          plainAmount(t.amount),
          t.status,
          t.ruleScore == null ? "-" : t.ruleScore.toFixed(2),
          t.modelScore == null ? "-" : t.modelScore.toFixed(2),
        ]),
        ["l", "l", "l", "l", "l", "r", "l", "r", "r"],
      );
    }

    // Activity Log
    sectionHeading(d.kind === "summary" ? "Recent Activity Log" : "Related Activity Log");
    if (d.audit && d.audit.length > 0) {
      drawTable(
        ["ID", "Time (IST)", "Who", "Action", "Detail"],
        [36, 52, 66, 92, 277.28],
        d.audit.map((e) => [`#${e.id}`, formatTime(e.at), e.actor, e.action, e.detail]),
        ["l", "l", "l", "l", "l"],
      );
    } else {
      ensure(18);
      txt("F1", 8.0, M, y - 8, "#575049", "No matching activity log entries recorded yet.");
      y -= 18;
    }

    // Plain-Text Template Output
    sectionHeading(d.shadow || d.kind === "summary" ? "Plain-Text Template Report" : "Server-Saved Template Report (fraud_cases.report)");
    const rawLines = [];
    const maxMono = approxChars(CW - 18, 6.9, true);
    for (const rawLine of pdfPreserveLines(d.rawText)) {
      if (rawLine.length <= maxMono) rawLines.push(rawLine);
      else {
        for (let i = 0; i < rawLine.length; i += maxMono) rawLines.push(rawLine.slice(i, i + maxMono));
      }
    }
    const monoLineH = 9.0;
    let rStart = 0;
    while (rStart < rawLines.length) {
      const avail = Math.floor((y - BOTTOM - 14) / monoLineH);
      if (avail < 4) { newPage(); continue; }
      const chunk = rawLines.slice(rStart, rStart + avail);
      const boxH = chunk.length * monoLineH + 12;
      rectFill(M, y, CW, boxH, "#FAF7F2");
      rectStroke(M, y, CW, boxH, "#DED4C3", 0.5);
      chunk.forEach((ln, i) => txt("F3", 6.9, M + 9, y - 12 - i * monoLineH, "#1C1917", ln));
      y -= boxH + 10;
      rStart += chunk.length;
    }

    if (ops.length > 0) pages.push(ops.join("\n"));
    const total = pages.length;
    const finalized = pages.map((content, idx) => {
      const fOps = [
        `0.50 w ${pdfHexRgb("#DED4C3")} RG ${M} 34 m ${M + CW} 34 l S`,
        `BT /F1 7.00 Tf ${pdfHexRgb("#7A7065")} rg 1 0 0 1 ${M} 22 Tm (${pdfEsc("MuleTrace | All data is simulated. Fixed template report (no AI).")}) Tj ET`,
        `BT /F2 7.00 Tf ${pdfHexRgb("#575049")} rg 1 0 0 1 ${(M + CW - 48).toFixed(2)} 22 Tm (${pdfEsc(`Page ${idx + 1} of ${total}`)}) Tj ET`,
      ];
      return content + "\n" + fOps.join("\n");
    });

    return assemblePdfBytes(finalized, jpgImg, {
      title: d.title,
      subject: d.eyebrow,
    });
  }

  async function triggerPdfDownload(dossier, btnId) {
    if (!dossier) return;
    if (btnId) setBtnLoading(btnId, true);
    try {
      const blob = await buildDossierPdfBlob(dossier);
      downloadBlob(`${dossier.filenameBase}.pdf`, blob);
      showToast("PDF dossier downloaded.", "ok");
    } catch (err) {
      showToast(err && err.message ? `PDF export failed: ${err.message}` : "PDF export failed.", "error");
    } finally {
      if (btnId) setBtnLoading(btnId, false);
    }
  }

  async function copyText(text, okMsg = "Report text copied to clipboard.") {
    try {
      await navigator.clipboard.writeText(text);
      showToast(okMsg, "ok");
    } catch {
      const ta = document.createElement("textarea");
      ta.value = text;
      ta.setAttribute("readonly", "");
      ta.style.position = "fixed";
      ta.style.left = "-9999px";
      document.body.appendChild(ta);
      ta.select();
      const copied = document.execCommand("copy");
      ta.remove();
      showToast(copied ? okMsg : "Could not copy automatically — download TXT instead.", copied ? "ok" : "error");
    }
  }

  function captureGraphSnapshot(isCaseOnly, label) {
    if (!state.cy || state.cy.elements().length === 0) return { dataUrl: null, caption: "" };
    try {
      const dataUrl = state.cy.png({ full: true, scale: 2, bg: "#FFFFFF" });
      const caption = isCaseOnly
        ? `Snapshot of ${label} graph trail captured at report generation time.`
        : "Snapshot of current live payment graph (all payments) captured at report generation time.";
      return { dataUrl, caption };
    } catch {
      return { dataUrl: null, caption: "" };
    }
  }

  function recommendedAction(acc, isShadow) {
    if (acc.role === "VICTIM") return "Protected victim — never hold";
    if (isShadow) {
      return acc.role === "SUSPECT"
        ? "Shadow mode — would freeze (review before switching to Auto hold)"
        : Number(acc.heldAmount) > 0
          ? `Shadow mode — would hold ${formatINR(acc.heldAmount)}`
          : "Shadow mode — monitor only";
    }
    if (acc.status === "FROZEN") return "Keep frozen pending investigation / security release";
    if (Number(acc.heldAmount) > 0) return "Partial hold active — own funds remain spendable";
    if (acc.role === "SUSPECT") return "Released / active — verify audit trail";
    return "No hold required";
  }

  function formatStamp() {
    const now = new Date();
    const ist = now.toLocaleString("en-IN", { timeZone: "Asia/Kolkata", dateStyle: "medium", timeStyle: "short" }) + " IST";
    const utc = now.toISOString().replace("T", " ").slice(0, 19) + " UTC";
    return { ist, utc, slug: now.toISOString().slice(0, 19).replace(/[:T]/g, "-") };
  }

  function buildTxLookup() {
    const map = new Map();
    for (const tx of state.transactions) map.set(tx.id, tx);
    return map;
  }

  function buildShadowText(c, stamp, accounts, transfers, matchingAudit) {
    const lines = [
      `${caseName(c)} (SHADOW ALERT — NOTHING HELD)`,
      `Generated on ${stamp.ist} (${stamp.utc})`,
      "",
      "Why it was flagged",
      ...(c.reasons && c.reasons.length ? c.reasons : ["No reasons returned."]).map((r) => `- ${r}`),
      "",
      "Estimated impact (nothing frozen)",
      `- Scam money traced: ${formatINR(c.sourceAmount)}`,
      `- Would hold if Auto hold were on: ${formatINR(c.heldAmount)}`,
      `- Withdrawn before alert: ${formatINR(c.withdrawnAmount)}`,
    ];
    if (Number(c.sentAfterAlert || 0) > 0) {
      lines.push(`- Sent after alert (shadow mode): ${formatINR(c.sentAfterAlert)}`);
    }
    lines.push("", "Accounts");
    for (const a of accounts) {
      lines.push(`- ${a.name} (A/C ${a.id}), ${a.role.toLowerCase()}, ${a.status}: would hold ${formatINR(a.heldAmount)}`);
    }
    lines.push("", "Money trail");
    for (const t of transfers) {
      const target = t.to == null ? "CASH OUT" : `${t.toName} (A/C ${t.to})`;
      lines.push(`- #${t.id} ${t.fromName} (A/C ${t.from}) -> ${target} ${formatINR(t.amount)} [${t.status}]`);
    }
    if (matchingAudit.length > 0) {
      lines.push("", "Related activity log");
      for (const e of matchingAudit) lines.push(`- #${e.id} ${formatTime(e.at)} ${e.actor} ${e.action}: ${e.detail}`);
    }
    lines.push("", "All data is simulated. Observation-only template report (not saved on server, no AI used).");
    return lines.join("\n");
  }

  function buildCaseDossier(c, serverText) {
    const stamp = formatStamp();
    const txMap = buildTxLookup();
    const isShadow = Boolean(c.shadow);
    const label = caseName(c);
    const accNames = new Map((c.accounts || []).map((a) => [Number(a.id), a.name || `Account #${a.id}`]));
    const nameOf = (id, fallback) => {
      if (id == null) return "CASH OUT";
      const txRef = fallback || accNames.get(Number(id));
      return txRef || `Account #${id}`;
    };

    const accounts = (c.accounts || []).map((a) => ({
      id: a.id,
      name: a.name || `Account #${a.id}`,
      role: a.role || "MULE",
      status: a.status || "ACTIVE",
      heldAmount: Number(a.heldAmount || 0),
      verified: isVerified(a.id),
      action: recommendedAction(a, isShadow),
    }));

    const transfers = (c.transfers || []).map((t) => {
      const full = txMap.get(t.id) || {};
      const toVal = t.type === "WITHDRAWAL" || t.to == null ? null : t.to;
      const mlVal = state.modelScores && state.modelScores[t.id] != null ? Number(state.modelScores[t.id]) : null;
      return {
        id: t.id,
        at: full.createdAt || null,
        from: t.from,
        fromName: nameOf(t.from, full.fromName),
        to: toVal,
        toName: toVal == null ? "CASH OUT" : nameOf(toVal, full.toName),
        type: t.type || full.type || "TRANSFER",
        amount: Number(t.amount || 0),
        status: t.status || full.status || "COMPLETED",
        ruleScore: full.riskScore == null ? null : Number(full.riskScore),
        modelScore: mlVal,
      };
    });

    const accIds = accounts.map((a) => String(a.id));
    const caseTagRe = new RegExp(`case\\s+#${caseNo(c.id)}\\b`, "i");
    const accIdRes = accIds.map((id) => new RegExp(`(?:#|account\\s+|a/c\\s+)${id}\\b`, "i"));
    const matchingAudit = state.auditLogs.filter((e) => {
      const detail = String(e.detail || "");
      if (!isShadow && caseTagRe.test(detail)) return true;
      if (accIdRes.some((re) => re.test(detail))) return true;
      const lower = detail.toLowerCase();
      return accounts.some((a) => a.name && a.name.length >= 3 && lower.includes(a.name.toLowerCase()));
    });

    const src = Number(c.sourceAmount || 0);
    const held = Number(c.heldAmount || 0);
    const lost = Number(c.withdrawnAmount || 0);
    const diff = src - (held + lost);
    const check = Math.abs(diff) < 0.01
      ? { tone: "is-ok", text: `✓ Conservation verified: ${formatINR(held)} (${isShadow ? "would hold" : "held"}) + ${formatINR(lost)} (withdrawn) = ${formatINR(src)} (scam amount)` }
      : diff > 0
        ? { tone: "is-released", text: `Released after review: ${formatINR(diff)} · ${formatINR(held)} held + ${formatINR(lost)} withdrawn + ${formatINR(diff)} released = ${formatINR(src)}` }
        : { tone: "is-bad", text: `⚠ Balance mismatch: ${formatINR(held + lost)} vs scam amount ${formatINR(src)}` };

    const maxMl = transfers.reduce((m, t) => (t.modelScore != null ? Math.max(m, t.modelScore) : m), -1);
    const mlSummary = maxMl >= 0
      ? { value: `Peak ${maxMl.toFixed(2)}`, note: "Logged only by xgb-1 ML service (500 ms timeout) — does NOT decide freezes." }
      : { value: "Not scored", note: "ML service (xgb-1) score unavailable for these transfers; rule alone flagged the trail." };

    const graphSnap = captureGraphSnapshot(state.viewMode === "case" && state.selectedCaseId === c.id, label);
    const suspect = accounts.find((a) => a.role === "SUSPECT");
    const rawText = serverText || buildShadowText(c, stamp, accounts, transfers, matchingAudit);

    return {
      kind: "case",
      caseId: c.id,
      shadow: isShadow,
      filenameBase: `muletrace-${isShadow ? "shadow-" + c.number : "case-" + caseNo(c.id)}-${stamp.slug}`,
      title: `${label} Forensic Dossier`,
      subtitle: `${suspect ? `${suspect.name} (A/C ${suspect.id}) · ` : ""}Generated ${stamp.ist} (${stamp.utc}) · Mode: ${state.rolloutMode}`,
      eyebrow: isShadow ? "SHADOW OBSERVATION · SIMULATED DATA" : "PARTIAL-FREEZE EVIDENCE PACK · SIMULATED DATA",
      badges: [
        { text: c.status, cls: isShadow ? "badge-shadow_alert" : c.status === "CLOSED" ? "badge-closed" : "badge-open" },
        { text: "SIMULATED DATA", cls: "badge-sim" },
        { text: "TEMPLATE · NO AI", cls: "badge-active" },
      ],
      notice: isShadow
        ? "Shadow mode observation only: no account was frozen and no money was held. Generated from live dashboard state by a fixed template (no AI). All data is simulated."
        : "Saved on the server via POST /api/cases/" + c.id + "/report. All data is simulated. Written from case data by a fixed template — no AI is involved.",
      kpis: [
        { label: isShadow ? "Would be held" : "Money held (saved)", value: formatINR(held), sub: src > 0 ? `${Math.round((held / src) * 100)}% of scam amount` : "—", tone: "kpi-tone-safe" },
        { label: "Scam amount", value: formatINR(src), sub: `${accounts.length} account(s) on trail`, tone: "kpi-tone-brand" },
        { label: "Withdrawn (lost)", value: formatINR(lost), sub: src > 0 ? `${Math.round((lost / src) * 100)}% exited before hold` : "—", tone: "kpi-tone-danger" },
        { label: "Rule risk score", value: Number(c.riskScore || 0).toFixed(2), sub: "Flag threshold: 0.80", tone: "kpi-tone-brown" },
      ],
      check,
      reasons: c.reasons && c.reasons.length ? [...c.reasons] : ["No reasons returned."],
      detectionCompare: {
        ruleValue: `${Number(c.riskScore || 0).toFixed(2)} (FLAGGED ≥ 0.80)`,
        ruleNote: "Velocity rule decides: fan_out_24h ≥ 4 and out_in_ratio_24h ≥ 0.60.",
        mlValue: mlSummary.value,
        mlNote: mlSummary.note,
      },
      graph: graphSnap,
      accounts,
      transfers,
      audit: matchingAudit,
      summaryCases: null,
      rawText,
      stamp,
    };
  }

  function buildSummaryDossier(caseEntries) {
    const stamp = formatStamp();
    const realCases = caseEntries.filter((c) => !c.shadow);
    const shadows = caseEntries.filter((c) => c.shadow);
    const totalSrc = realCases.reduce((s, c) => s + Number(c.sourceAmount || 0), 0);
    const totalHeld = realCases.reduce((s, c) => s + Number(c.heldAmount || 0), 0);
    const totalLost = realCases.reduce((s, c) => s + Number(c.withdrawnAmount || 0), 0);
    const shadowWouldHold = shadows.reduce((s, c) => s + Number(c.heldAmount || 0), 0);
    const openCount = realCases.filter((c) => c.status === "OPEN").length;

    const lines = [
      "MuleTrace Shift Summary Report",
      `Generated on ${stamp.ist} (${stamp.utc})`,
      `Current rollout mode: ${state.rolloutMode}`,
      "",
      `Real cases: ${realCases.length} (${openCount} open)`,
      `- Total scam money traced: ${formatINR(totalSrc)}`,
      `- Total money held (saved): ${formatINR(totalHeld)}`,
      `- Total withdrawn (lost): ${formatINR(totalLost)}`,
      `Shadow alerts (nothing held): ${shadows.length} (would hold ${formatINR(shadowWouldHold)})`,
      "",
      "Case breakdown",
      ...caseEntries.map((c) => `- ${caseName(c)} [${c.status}] · Score ${Number(c.riskScore || 0).toFixed(2)} · Scam ${formatINR(c.sourceAmount)} · ${c.shadow ? "Would hold" : "Held"} ${formatINR(c.heldAmount)} · Lost ${formatINR(c.withdrawnAmount)}`),
      "",
      "All data is simulated. Written by a fixed template — no AI is involved.",
    ];

    const diff = totalSrc - (totalHeld + totalLost);
    const check = realCases.length === 0
      ? { tone: "is-released", text: `Shadow alerts only (${shadows.length}) — nothing frozen or held.` }
      : Math.abs(diff) < 0.01
        ? { tone: "is-ok", text: `✓ Real cases balance: ${formatINR(totalHeld)} held + ${formatINR(totalLost)} lost = ${formatINR(totalSrc)} scam amount` }
        : { tone: "is-released", text: `Real cases balance: ${formatINR(totalHeld)} held + ${formatINR(totalLost)} lost + ${formatINR(diff)} released = ${formatINR(totalSrc)}` };

    return {
      kind: "summary",
      caseId: null,
      shadow: false,
      filenameBase: `muletrace-summary-${stamp.slug}`,
      title: "All Cases Shift Summary",
      subtitle: `${realCases.length} saved case(s), ${shadows.length} shadow alert(s) · Generated ${stamp.ist} (${stamp.utc})`,
      eyebrow: "EXECUTIVE SHIFT REPORT · SIMULATED DATA",
      badges: [
        { text: `${caseEntries.length} TOTAL`, cls: "badge-open" },
        { text: state.rolloutMode, cls: "badge-sim" },
        { text: "TEMPLATE · NO AI", cls: "badge-active" },
      ],
      notice: "Combined summary across active cases and shadow alerts currently visible in your space. Shadow alert amounts are tracked separately and never counted as held money. All data is simulated.",
      kpis: [
        { label: "Total held (saved)", value: formatINR(totalHeld), sub: totalSrc > 0 ? `${Math.round((totalHeld / totalSrc) * 100)}% of real cases` : "No saved cases", tone: "kpi-tone-safe" },
        { label: "Total scam amount", value: formatINR(totalSrc), sub: `${realCases.length} real case(s)`, tone: "kpi-tone-brand" },
        { label: "Total withdrawn", value: formatINR(totalLost), sub: totalSrc > 0 ? `${Math.round((totalLost / totalSrc) * 100)}% lost` : "—", tone: "kpi-tone-danger" },
        { label: "Shadow would-hold", value: formatINR(shadowWouldHold), sub: `${shadows.length} shadow alert(s)`, tone: "kpi-tone-brown" },
      ],
      check,
      reasons: [],
      detectionCompare: null,
      graph: captureGraphSnapshot(false, "all payments"),
      accounts: [],
      transfers: [],
      audit: state.auditLogs.slice(0, 20),
      summaryCases: caseEntries.map((c) => ({
        name: caseName(c),
        shadow: Boolean(c.shadow),
        suspect: c.suspectName || (c.accounts && (c.accounts.find((a) => a.role === "SUSPECT") || {}).name) || `A/C ${c.suspectAccountId}`,
        status: c.status,
        riskScore: Number(c.riskScore || 0),
        sourceAmount: Number(c.sourceAmount || 0),
        heldAmount: Number(c.heldAmount || 0),
        withdrawnAmount: Number(c.withdrawnAmount || 0),
        accountsCount: (c.accounts || []).length,
      })),
      rawText: lines.join("\n"),
      stamp,
    };
  }

  function makeDossierTable(headers, rows, numericCols = new Set()) {
    const wrap = makeEl("div", undefined, "dossier-table-wrap");
    const table = makeEl("table", undefined, "dossier-table");
    const thead = makeEl("thead");
    const htr = makeEl("tr");
    headers.forEach((h, i) => htr.appendChild(makeEl("th", h, numericCols.has(i) ? "num" : "")));
    thead.appendChild(htr);
    const tbody = makeEl("tbody");
    for (const r of rows) {
      const tr = makeEl("tr");
      r.forEach((cell, i) => {
        const td = makeEl("td", undefined, numericCols.has(i) ? "num mono" : "");
        if (cell instanceof Node) td.appendChild(cell);
        else td.textContent = String(cell == null ? "—" : cell);
        tr.appendChild(td);
      });
      tbody.appendChild(tr);
    }
    table.append(thead, tbody);
    wrap.appendChild(table);
    return wrap;
  }

  function renderDossierSheet(container, d) {
    container.replaceChildren();

    const head = makeEl("div", undefined, "dossier-head");
    const headLeft = makeEl("div");
    headLeft.append(
      makeEl("span", d.eyebrow, "dossier-eyebrow"),
      makeEl("h2", d.title, "dossier-title"),
      makeEl("p", d.subtitle, "dossier-sub"),
    );
    const badges = makeEl("div", undefined, "dossier-badges");
    for (const b of d.badges) badges.appendChild(makeEl("span", b.text, `badge ${b.cls}`));
    head.append(headLeft, badges);

    const notice = makeEl("div", d.notice, "dossier-notice");

    const kpiRow = makeEl("div", undefined, "dossier-kpis");
    for (const k of d.kpis) {
      const cell = makeEl("div", undefined, `dossier-kpi ${k.tone}`);
      cell.append(makeEl("small", k.label), makeEl("strong", k.value), makeEl("span", k.sub));
      kpiRow.appendChild(cell);
    }

    const check = makeEl("div", d.check.text, `dossier-check ${d.check.tone}`);
    container.append(head, notice, kpiRow, check);

    if (d.graph && d.graph.dataUrl) {
      const sec = makeEl("section", undefined, "dossier-section");
      sec.appendChild(makeEl("h4", "Payment Graph Snapshot"));
      const frame = makeEl("div", undefined, "dossier-graph-frame");
      const img = makeEl("img");
      img.src = d.graph.dataUrl;
      img.alt = d.title + " payment graph snapshot";
      frame.append(img, makeEl("p", d.graph.caption, "dossier-graph-cap"));
      sec.appendChild(frame);
      container.appendChild(sec);
    }

    if (d.summaryCases) {
      const sec = makeEl("section", undefined, "dossier-section");
      sec.appendChild(makeEl("h4", "Cases & Shadow Alerts Breakdown"));
      if (d.summaryCases.length === 0) {
        sec.appendChild(makeEl("p", "No cases or shadow alerts recorded yet.", "dossier-empty"));
      } else {
        sec.appendChild(makeDossierTable(
          ["Case", "Suspect", "Status", "Risk", "Scam (₹)", "Held / Would hold", "Lost (₹)"],
          d.summaryCases.map((sc) => [
            sc.name,
            sc.suspect,
            makeEl("span", sc.status, "badge " + (sc.shadow ? "badge-shadow_alert" : sc.status === "CLOSED" ? "badge-closed" : "badge-open")),
            sc.riskScore.toFixed(2),
            formatINR(sc.sourceAmount),
            sc.shadow ? `would hold ${formatINR(sc.heldAmount)}` : formatINR(sc.heldAmount),
            formatINR(sc.withdrawnAmount),
          ]),
          new Set([3, 4, 5, 6]),
        ));
      }
      container.appendChild(sec);
    }

    if (d.reasons && d.reasons.length > 0) {
      const sec = makeEl("section", undefined, "dossier-section");
      sec.appendChild(makeEl("h4", "Why It Was Flagged & Detection Transparency"));
      const ul = makeEl("ul", undefined, "dossier-reasons");
      for (const r of d.reasons) ul.appendChild(makeEl("li", r));
      sec.appendChild(ul);
      if (d.detectionCompare) {
        const grid = makeEl("div", undefined, "dossier-compare-grid");
        const ruleBox = makeEl("div", undefined, "dossier-compare-box");
        ruleBox.append(makeEl("small", "Rule Decision (Decides Freeze)"), makeEl("strong", d.detectionCompare.ruleValue), makeEl("p", d.detectionCompare.ruleNote));
        const mlBox = makeEl("div", undefined, "dossier-compare-box");
        mlBox.append(makeEl("small", "ML Model Score (Logged Only)"), makeEl("strong", d.detectionCompare.mlValue), makeEl("p", d.detectionCompare.mlNote));
        grid.append(ruleBox, mlBox);
        sec.appendChild(grid);
      }
      container.appendChild(sec);
    }

    if (d.accounts && d.accounts.length > 0) {
      const sec = makeEl("section", undefined, "dossier-section");
      sec.appendChild(makeEl("h4", `Accounts on the Trail (${d.accounts.length})`));
      sec.appendChild(makeDossierTable(
        ["Account", "Role", "Status", d.shadow ? "Would hold" : "Held", "Recommended action"],
        d.accounts.map((a) => {
          const accCell = makeEl("span");
          accCell.append(makeEl("strong", a.name), document.createTextNode(` · A/C ${a.id}`));
          if (a.verified) accCell.append(document.createTextNode(" "), makeEl("span", "✓ Verified", "badge badge-active"));
          return [
            accCell,
            makeEl("span", a.role, `badge badge-${String(a.role).toLowerCase()}`),
            makeEl("span", a.status, `badge ${(a.status === "FROZEN" || a.status === "WOULD FREEZE") ? "badge-frozen" : "badge-active"}`),
            formatINR(a.heldAmount),
            a.action,
          ];
        }),
        new Set([3]),
      ));
      container.appendChild(sec);
    }

    if (d.transfers && d.transfers.length > 0) {
      const sec = makeEl("section", undefined, "dossier-section");
      sec.appendChild(makeEl("h4", `Chronological Money Trail (${d.transfers.length} payments)`));
      sec.appendChild(makeDossierTable(
        ["Tx", "Time (IST)", "From", "To", "Type", "Amount", "Status", "Rule", "ML"],
        d.transfers.map((t) => [
          `#${t.id}`,
          formatTime(t.at),
          `${t.fromName} (#${t.from})`,
          t.to == null ? "CASH OUT" : `${t.toName} (#${t.to})`,
          t.type,
          formatINR(t.amount),
          makeEl("span", t.status, `badge ${t.status === "BLOCKED" ? "badge-blocked" : "badge-completed"}`),
          t.ruleScore == null ? "—" : t.ruleScore.toFixed(2),
          t.modelScore == null ? "—" : t.modelScore.toFixed(2),
        ]),
        new Set([5, 7, 8]),
      ));
      container.appendChild(sec);
    }

    const auditSec = makeEl("section", undefined, "dossier-section");
    auditSec.appendChild(makeEl("h4", d.kind === "summary" ? "Recent Activity Log" : "Related Activity Log"));
    if (d.audit && d.audit.length > 0) {
      auditSec.appendChild(makeDossierTable(
        ["ID", "Time (IST)", "Who", "Action", "Detail"],
        d.audit.map((e) => [`#${e.id}`, formatTime(e.at), e.actor, e.action, e.detail]),
      ));
    } else {
      auditSec.appendChild(makeEl("p", "No matching activity log entries recorded yet.", "dossier-empty"));
    }
    container.appendChild(auditSec);

    const rawSec = makeEl("section", undefined, "dossier-section");
    rawSec.appendChild(makeEl("h4", d.shadow || d.kind === "summary" ? "Plain-Text Template Report" : "Server-Saved Template Report (fraud_cases.report)"));
    rawSec.appendChild(makeEl("pre", d.rawText, "dossier-raw-pre"));
    container.appendChild(rawSec);
  }

  function buildStandaloneHtml(d) {
    const doc = document.implementation.createHTMLDocument(d.title);
    const meta = doc.createElement("meta");
    meta.setAttribute("charset", "utf-8");
    const title = doc.createElement("title");
    title.textContent = d.title + " | MuleTrace";
    const style = doc.createElement("style");
    style.textContent = `
      :root { --color-bg:#FAF7F2; --color-surface-1:#FFFFFF; --color-surface-2:#F2ECE1; --color-border:#DED4C3; --color-border-strong:#C9BCAA; --color-text:#1C1917; --color-text-secondary:#575049; --color-text-muted:#7A7065; --color-accent:#B45309; --color-accent-deep:#92400E; --state-safe:#067647; --state-danger:#B42318; --font-display:"Bricolage Grotesque",Georgia,serif; --font-body:"Manrope",Georgia,sans-serif; --font-mono:"JetBrains Mono",Consolas,monospace; }
      * { box-sizing:border-box; }
      body { margin:0; padding:28px 18px; background:var(--color-bg); color:var(--color-text); font:14px/1.45 var(--font-body); -webkit-print-color-adjust:exact; print-color-adjust:exact; }
      .report-sheet { max-width:940px; margin:0 auto; background:var(--color-surface-1); border:1px solid var(--color-border-strong); border-radius:4px; padding:30px 32px; display:flex; flex-direction:column; gap:20px; }
      .dossier-head { display:flex; justify-content:space-between; align-items:flex-start; gap:16px; flex-wrap:wrap; padding-bottom:16px; border-bottom:2px solid #3E2723; }
      .dossier-eyebrow { display:block; font:700 11px var(--font-mono); letter-spacing:0.08em; color:var(--color-accent-deep); margin-bottom:4px; }
      .dossier-title { margin:0; font:800 28px/1.05 var(--font-display); letter-spacing:-0.03em; color:#3E2723; }
      .dossier-sub { margin:6px 0 0; font-size:13px; color:var(--color-text-secondary); }
      .dossier-badges { display:flex; gap:6px; flex-wrap:wrap; }
      .badge { display:inline-flex; align-items:center; padding:2px 8px; border-radius:3px; font:700 10.5px/16px var(--font-mono); letter-spacing:0.04em; text-transform:uppercase; border:1px solid var(--color-border-strong); background:var(--color-surface-2); color:var(--color-text); }
      .badge-sim,.badge-mule { background:#FFFBEB; border-color:rgba(180,83,9,0.4); color:var(--color-accent-deep); }
      .badge-active,.badge-completed { background:#ECFDF3; border-color:rgba(6,118,71,0.35); color:var(--state-safe); }
      .badge-open,.badge-frozen,.badge-blocked,.badge-suspect,.badge-shadow_alert { background:#FEF2F2; border-color:rgba(180,35,24,0.35); color:var(--state-danger); }
      .dossier-notice { padding:10px 14px; border-radius:4px; background:var(--color-bg); border:1px solid var(--color-border); border-left:3px solid #3E2723; font-size:12.5px; color:var(--color-text-secondary); }
      .dossier-kpis { display:grid; grid-template-columns:repeat(4,minmax(0,1fr)); border:1px solid var(--color-border-strong); border-radius:4px; overflow:hidden; }
      .dossier-kpi { padding:14px 16px; border-top:3px solid var(--color-border-strong); border-right:1px solid var(--color-border); }
      .dossier-kpi:last-child { border-right:none; }
      .dossier-kpi small { display:block; font-size:11px; font-weight:700; text-transform:uppercase; letter-spacing:0.05em; color:var(--color-text-muted); margin-bottom:4px; }
      .dossier-kpi strong { display:block; font:800 22px/1.1 var(--font-display); font-variant-numeric:tabular-nums; }
      .dossier-kpi span { display:block; margin-top:4px; font-size:11.5px; color:var(--color-text-secondary); }
      .kpi-tone-safe { border-top-color:var(--state-safe); } .kpi-tone-safe strong { color:var(--state-safe); }
      .kpi-tone-brand { border-top-color:var(--color-accent); }
      .kpi-tone-danger { border-top-color:var(--state-danger); } .kpi-tone-danger strong { color:var(--state-danger); }
      .kpi-tone-brown { border-top-color:#3E2723; }
      .dossier-check { padding:10px 14px; border-radius:4px; font:600 12px var(--font-mono); border:1px solid var(--color-border); }
      .is-ok { color:var(--state-safe); border-color:rgba(6,118,71,0.35); background:#ECFDF3; }
      .is-released { color:var(--color-accent-deep); border-color:rgba(180,83,9,0.35); background:#FFFBEB; }
      .is-bad { color:var(--state-danger); border-color:rgba(180,35,24,0.35); background:#FEF2F2; }
      .dossier-section { display:flex; flex-direction:column; gap:10px; break-inside:avoid; }
      .dossier-section h4 { margin:0; font:800 16px var(--font-display); color:#3E2723; padding-bottom:6px; border-bottom:1px solid var(--color-border); }
      .dossier-reasons { margin:0; padding-left:18px; font-size:13px; }
      .dossier-compare-grid { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:10px; }
      .dossier-compare-box { padding:12px 14px; border:1px solid var(--color-border); border-radius:4px; background:var(--color-bg); }
      .dossier-compare-box small { display:block; font:700 10.5px var(--font-mono); text-transform:uppercase; color:var(--color-text-muted); margin-bottom:3px; }
      .dossier-compare-box strong { font:700 14px var(--font-mono); color:#3E2723; }
      .dossier-compare-box p { margin:4px 0 0; font-size:12px; color:var(--color-text-secondary); }
      .dossier-graph-frame { border:1px solid var(--color-border); border-radius:4px; padding:10px; text-align:center; background:#FFFFFF; }
      .dossier-graph-frame img { max-width:100%; max-height:420px; height:auto; display:block; margin:0 auto; }
      .dossier-graph-cap { margin:6px 0 0; font-size:11.5px; color:var(--color-text-muted); }
      .dossier-table-wrap { border:1px solid var(--color-border); border-radius:4px; overflow-x:auto; }
      .dossier-table { width:100%; border-collapse:collapse; font-size:12.5px; }
      .dossier-table th,.dossier-table td { padding:8px 10px; text-align:left; border-bottom:1px solid var(--color-border); }
      .dossier-table th { background:var(--color-surface-2); font-size:11px; text-transform:uppercase; color:var(--color-text-secondary); }
      .dossier-table tbody tr:nth-child(even) { background:rgba(242,236,225,0.28); }
      .dossier-table .num { text-align:right; font-family:var(--font-mono); white-space:nowrap; }
      .dossier-raw-pre { margin:0; padding:12px 14px; border:1px solid var(--color-border); border-radius:4px; background:var(--color-bg); font:11.5px/1.55 var(--font-mono); white-space:pre-wrap; }
      .dossier-empty { margin:0; font-size:12.5px; color:var(--color-text-secondary); }
      @media print { body { background:#FFFFFF; padding:0; } .report-sheet { border:none; padding:0; } }
    `;
    doc.head.append(meta, title, style);
    const sheet = doc.createElement("article");
    sheet.className = "report-sheet";
    renderDossierSheet(sheet, d);
    doc.body.appendChild(sheet);
    return "<!doctype html>\n" + doc.documentElement.outerHTML;
  }

  function buildDossierCsv(d) {
    const rows = [];
    if (d.kind === "summary") {
      rows.push(["case", "suspect", "shadow", "status", "risk_score", "scam_amount_inr", "held_or_would_hold_inr", "withdrawn_inr", "accounts_count"]);
      for (const sc of d.summaryCases || []) {
        rows.push([sc.name, sc.suspect, sc.shadow ? "yes" : "no", sc.status, sc.riskScore.toFixed(2), plainAmount(sc.sourceAmount), plainAmount(sc.heldAmount), plainAmount(sc.withdrawnAmount), sc.accountsCount]);
      }
    } else {
      rows.push(["section", "id", "time_utc", "account_or_from", "role_or_to", "type_or_status", "amount_inr", "status_or_verified", "rule_score", "ml_score", "note"]);
      for (const a of d.accounts || []) {
        rows.push(["account", a.id, d.stamp.utc, a.name, a.role, a.status, plainAmount(a.heldAmount), a.verified ? "VERIFIED" : "UNVERIFIED", "", "", a.action]);
      }
      for (const t of d.transfers || []) {
        rows.push(["transfer", t.id, t.at || "", `${t.fromName} (#${t.from})`, t.to == null ? "CASH OUT" : `${t.toName} (#${t.to})`, t.type, plainAmount(t.amount), t.status, t.ruleScore == null ? "" : t.ruleScore.toFixed(2), t.modelScore == null ? "" : t.modelScore.toFixed(2), ""]);
      }
      for (const e of d.audit || []) {
        rows.push(["audit", e.id, e.at || "", e.actor, e.action, "", "", "", "", "", e.detail]);
      }
    }
    return rows.map((row) => row.map(csvField).join(",")).join("\n") + "\n";
  }

  function renderReportPreview(c) {
    const card = el("case-report-preview");
    const btn = el("btn-report");
    if (!card || !btn) return;
    const cached = c && state.reportCache.get(c.id);
    btn.textContent = cached ? "Open / update report" : "Generate report";
    if (!cached) {
      card.classList.add("hidden");
      return;
    }
    el("case-report-meta").textContent = `${cached.shadow ? "Shadow report" : "Saved report"} · ${cached.stamp.ist}`;
    el("case-report-text").textContent = cached.rawText;
    card.classList.remove("hidden");
  }

  function openReportModal(dossier) {
    state.activeReport = dossier;
    el("report-modal-title").textContent = dossier.title;
    el("report-modal-sub").textContent = dossier.eyebrow;
    renderDossierSheet(el("report-sheet"), dossier);
    el("report-modal").classList.remove("hidden");
  }

  function closeReportModal() {
    state.activeReport = null;
    const modal = el("report-modal");
    if (modal) modal.classList.add("hidden");
  }

  async function handleReport() {
    const c = state.selectedCase;
    if (!c) return;
    setBtnLoading("btn-report", true);
    try {
      let serverText = null;
      if (!c.shadow) {
        const res = await apiFetch(`/api/cases/${c.id}/report`, { method: "POST" });
        serverText = (res && res.report) || "Empty report returned.";
      }
      const dossier = buildCaseDossier(c, serverText);
      state.reportCache.set(c.id, dossier);
      renderReportPreview(c);
      openReportModal(dossier);
      showToast(c.shadow ? "Shadow observation report ready." : "Case dossier generated & saved.", "ok");
    } catch (err) {
      if (err.status !== 401) showToast(err.message || "Report endpoint unavailable.", "error");
    } finally {
      setBtnLoading("btn-report", false);
    }
  }

  async function handleExportAll() {
    if (state.cases.length === 0) return;
    setBtnLoading("btn-export-all", true);
    try {
      const enriched = await Promise.all(state.cases.map(async (c) => {
        if (c.shadow) return c;
        try {
          return await apiFetch(`/api/cases/${c.id}`);
        } catch {
          return c;
        }
      }));
      const dossier = buildSummaryDossier(enriched);
      openReportModal(dossier);
      showToast("Shift summary dossier ready.", "ok");
    } catch (err) {
      if (err.status !== 401) showToast(err.message || "Could not build summary report.", "error");
    } finally {
      setBtnLoading("btn-export-all", false);
    }
  }

  function wireControls() {
    el("btn-start").addEventListener("click", handleStart);
    el("btn-scam").addEventListener("click", handleScam);
    el("btn-reset").addEventListener("click", handleReset);
    el("btn-report").addEventListener("click", handleReport);
    el("btn-export-all").addEventListener("click", handleExportAll);
    el("btn-report-open").addEventListener("click", () => {
      const cached = state.selectedCase && state.reportCache.get(state.selectedCase.id);
      if (cached) openReportModal(cached);
    });
    el("btn-report-pdf").addEventListener("click", () => {
      const cached = state.selectedCase && state.reportCache.get(state.selectedCase.id);
      if (cached) triggerPdfDownload(cached, "btn-report-pdf");
    });
    el("btn-report-copy").addEventListener("click", () => {
      const cached = state.selectedCase && state.reportCache.get(state.selectedCase.id);
      if (cached) copyText(cached.rawText);
    });
    el("btn-report-html").addEventListener("click", () => {
      const cached = state.selectedCase && state.reportCache.get(state.selectedCase.id);
      if (cached) {
        downloadFile(`${cached.filenameBase}.html`, buildStandaloneHtml(cached), "text/html");
        showToast("HTML dossier downloaded.", "ok");
      }
    });
    el("btn-report-csv").addEventListener("click", () => {
      const cached = state.selectedCase && state.reportCache.get(state.selectedCase.id);
      if (cached) {
        downloadFile(`${cached.filenameBase}.csv`, buildDossierCsv(cached), "text/csv");
        showToast("CSV export downloaded.", "ok");
      }
    });

    el("report-modal-close").addEventListener("click", closeReportModal);
    el("report-modal").addEventListener("click", (e) => {
      if (e.target.id === "report-modal") closeReportModal();
    });
    el("report-act-pdf").addEventListener("click", () => {
      if (state.activeReport) triggerPdfDownload(state.activeReport, "report-act-pdf");
    });
    el("report-act-print").addEventListener("click", () => window.print());
    el("report-act-html").addEventListener("click", () => {
      if (!state.activeReport) return;
      downloadFile(`${state.activeReport.filenameBase}.html`, buildStandaloneHtml(state.activeReport), "text/html");
      showToast("HTML dossier downloaded.", "ok");
    });
    el("report-act-csv").addEventListener("click", () => {
      if (!state.activeReport) return;
      downloadFile(`${state.activeReport.filenameBase}.csv`, buildDossierCsv(state.activeReport), "text/csv");
      showToast("CSV export downloaded.", "ok");
    });
    el("report-act-txt").addEventListener("click", () => {
      if (!state.activeReport) return;
      downloadFile(`${state.activeReport.filenameBase}.txt`, state.activeReport.rawText + "\n", "text/plain");
      showToast("Text report downloaded.", "ok");
    });
    el("report-act-copy").addEventListener("click", () => {
      if (state.activeReport) copyText(state.activeReport.rawText);
    });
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
      if (e.key === "Escape") {
        if (!el("report-modal").classList.contains("hidden")) closeReportModal();
        else if (!el("release-modal").classList.contains("hidden")) closeReleaseModal();
      }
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
