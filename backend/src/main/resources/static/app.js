/* MuleTrace dashboard: live Cytoscape graph, polled every 2s. Styling follows DESIGN.md. */
(() => {
  const POLL_MS = 2000;
  const MAX_FEED_ROWS = 60;
  const CASH_NODE_ID = "CASH_OUT";

  const state = {
    afterId: 0,
    transactions: [],
    txById: new Set(),
    cases: [],
    selectedCaseId: null,
    selectedCase: null,
    viewMode: "all", // "all" | "case"
    autoSwitchedCaseId: null,
    polling: false,
    cy: null,
    toastTimer: null,
    layoutSig: "",
    pendingRelease: null,
    accountFilter: "all", // "all" | "frozen" | "mule" | "held" | "victim"
    initialLoadDone: false,
    freshTxIds: new Map(), // txId -> expiresAt ms (900ms warm flash)
    prevKpis: { held: null, source: null, lost: null, cases: null },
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
    const headers = options.body ? { "Content-Type": "application/json", ...(options.headers || {}) } : options.headers;
    const res = await fetch(path, { ...options, headers });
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
            "color": "#14143A",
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
            "border-color": "#7C80B0",
            "width": 60,
            "height": 60,
          },
        },
        { selector: 'node[role="VICTIM"]', style: { "background-color": "#DBEAFE", "border-color": "#2563EB", "border-width": 2.5, "width": 68, "height": 68 } },
        { selector: 'node[role="SUSPECT_RELEASED"]', style: { "background-color": "#D1FAE5", "border-color": "#059669", "border-width": 2.5, "color": "#065F46", "width": 78, "height": 78 } },
        { selector: 'node[role="SUSPECT"]', style: { "background-color": "#FFE4EA", "border-color": "#E11D48", "border-width": 3, "color": "#9F1239", "width": 84, "height": 84 } },
        { selector: 'node[role="MULE_HELD"]', style: { "background-color": "#FFEDD5", "border-color": "#F97316", "border-width": 2.5, "color": "#7C2D12", "width": 80, "height": 80 } },
        { selector: 'node[role="MULE_CLEAR"]', style: { "background-color": "#ECEEFF", "border-color": "#7C80B0", "border-style": "dashed", "border-width": 2, "color": "#3F4277", "width": 68, "height": 68 } },
        { selector: 'node[role="BLOCKED_TARGET"]', style: { "background-color": "#FFFFFF", "border-color": "#9BA0D0", "border-width": 2, "color": "#3F4277", "width": 62, "height": 62 } },
        { selector: 'node[role="CASH_OUT"]', style: { "shape": "diamond", "background-color": "#F3E8FF", "border-color": "#9333EA", "border-width": 2.5, "color": "#6B21A8", "font-size": 9.5, "width": 88, "height": 60 } },
        {
          selector: "edge",
          style: {
            "curve-style": "straight",
            "target-arrow-shape": "triangle",
            "arrow-scale": 0.95,
            "width": 1.8,
            "line-color": "#7C80B0",
            "target-arrow-color": "#7C80B0",
            "label": "data(label)",
            "font-family": "JetBrains Mono, monospace",
            "font-size": 10,
            "font-weight": 600,
            "color": "#14143A",
            "text-rotation": "none",
            "text-background-shape": "roundrectangle",
            "text-background-color": "#FFFFFF",
            "text-background-opacity": 0.96,
            "text-background-padding": 4,
            "text-border-width": 1,
            "text-border-opacity": 0.9,
            "text-border-color": "#D5D9F5",
          },
        },
        { selector: 'edge[kind="SOURCE"]', style: { "width": 2.4, "line-color": "#2563EB", "target-arrow-color": "#2563EB", "color": "#1D4ED8", "line-style": "dashed", "line-dash-pattern": [8, 6], "text-border-color": "#2563EB" } },
        { selector: 'edge[kind="CASE"]', style: { "width": 2.4, "line-color": "#F97316", "target-arrow-color": "#F97316", "color": "#C2410C", "line-style": "dashed", "line-dash-pattern": [8, 6], "text-border-color": "#F97316" } },
        { selector: 'edge[kind="WITHDRAWAL"]', style: { "width": 2.2, "line-color": "#9333EA", "target-arrow-color": "#9333EA", "color": "#7E22CE", "line-style": "dashed", "line-dash-pattern": [5, 5], "text-border-color": "#9333EA" } },
        { selector: 'edge[kind="BLOCKED"]', style: { "width": 2.2, "line-style": "dashed", "line-dash-pattern": [6, 5], "line-color": "#E11D48", "target-arrow-color": "#E11D48", "color": "#E11D48", "text-border-color": "#FDA4AF" } },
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
      if (accInfo.role === "SUSPECT") {
        return accInfo.status === "FROZEN" ? "SUSPECT" : "SUSPECT_RELEASED";
      }
      if (accInfo.role === "MULE") {
        return Number(accInfo.heldAmount) > 0 ? "MULE_HELD" : "MULE_CLEAR";
      }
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
      for (const tr of caseDetail.transfers || []) {
        caseTxIds.add(tr.id);
      }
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
      const role = buildNodeRole(info, isBlockedTarget);
      let label = displayName;
      if (info && info.role === "VICTIM") {
        label += "\nACTIVE";
      } else if (info && info.role === "SUSPECT") {
        label += info.status === "FROZEN"
          ? `\nFROZEN\n${formatINR(info.heldAmount)}`
          : "\nACTIVE\nReleased";
      } else if (info && info.role === "MULE") {
        label += Number(info.heldAmount) > 0
          ? `\nHeld ${formatINR(info.heldAmount)}`
          : "\n₹0 held";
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
      for (const acc of caseDetail.accounts || []) {
        addNode(acc.id, acc.name);
      }
      for (const tr of caseDetail.transfers || []) {
        const fromId = String(tr.from);
        const toId = tr.type === "WITHDRAWAL" || tr.to == null ? CASH_NODE_ID : String(tr.to);
        addNode(fromId);
        addNode(toId);
        const kind = edgeKind(tr, true);
        const lbl = tr.status === "BLOCKED" ? `BLOCKED ${formatINR(tr.amount)}` : formatINR(tr.amount);
        edgesList.push({ data: { id: `tx-${tr.id}`, source: fromId, target: toId, label: lbl, kind } });
        if (tr.status === "BLOCKED") blockedCount++; else completedCount++;
      }
      // Show blocked attempts by the suspect right alongside the case trail
      for (const tx of state.transactions) {
        if (tx.status === "BLOCKED" && suspectIds.has(String(tx.from)) && !caseTxIds.has(tx.id)) {
          const fromId = String(tx.from);
          const toId = tx.to == null ? CASH_NODE_ID : String(tx.to);
          addNode(toId, tx.toName, true);
          edgesList.push({
            data: {
              id: `tx-${tx.id}`,
              source: fromId,
              target: toId,
              label: `BLOCKED ${formatINR(tx.amount)}`,
              kind: "BLOCKED",
            },
          });
          blockedCount++;
        }
      }
    } else {
      for (const tx of state.transactions) {
        const fromId = String(tx.from);
        const toId = tx.type === "WITHDRAWAL" || tx.to == null ? CASH_NODE_ID : String(tx.to);
        addNode(fromId, tx.fromName);
        addNode(toId, tx.toName, tx.status === "BLOCKED");
        const kind = edgeKind(tx, caseTxIds.has(tx.id));
        const lbl = tx.status === "BLOCKED" ? `BLOCKED ${formatINR(tx.amount)}` : formatINR(tx.amount);
        edgesList.push({ data: { id: `tx-${tx.id}`, source: fromId, target: toId, label: lbl, kind } });
        if (tx.status === "BLOCKED") blockedCount++; else completedCount++;
      }
    }

    // payments between the same two accounts would be drawn on top of each other, so join them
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
    el("graph-sub").textContent = useCaseOnly
      ? `Case #${caseDetail.id} trail · ${nodesMap.size} accounts · ${completedCount} completed · ${blockedCount} blocked`
      : totalElements === 0
        ? "Waiting for transfers…"
        : `${nodesMap.size} accounts · ${completedCount} completed · ${blockedCount} blocked`;

    // Deterministic hierarchical layout for Selected Case (Victim -> Suspect -> Mules -> Cash Out, Blocked right)
    if (useCaseOnly) {
      const positions = new Map();
      const victims = [];
      const suspects = [];
      const mules = [];
      const blockedTargets = [];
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
        if (!positions.has(node.data.id)) positions.set(node.data.id, { x: 0, y: 0 });
        node.position = positions.get(node.data.id);
      }
    }

    const elements = [...nodesMap.values(), ...edgesList];
    const sig = [...nodesMap.keys()].sort().join(",") + "|" + edgesList.map((e) => e.data.id).sort().join(",") + "|" + state.viewMode + "|" + (caseDetail ? caseDetail.id : "none");

    const needsLayout = elements.length > 0 && sig !== state.layoutSig;
    const savedPos = new Map();
    if (!needsLayout && !useCaseOnly) {
      state.cy.nodes().forEach((n) => savedPos.set(n.id(), { ...n.position() }));
    }

    state.cy.batch(() => {
      state.cy.elements().remove();
      if (elements.length > 0) {
        if (!needsLayout && !useCaseOnly) {
          for (const elObj of elements) {
            if (elObj.data && savedPos.has(elObj.data.id)) {
              elObj.position = savedPos.get(elObj.data.id);
            }
          }
        }
        state.cy.add(elements);
      }
    });

    if (needsLayout) {
      state.layoutSig = sig;
      state.cy.resize();
      if (useCaseOnly) {
        state.cy.fit(undefined, 44);
      } else {
        state.cy.layout({
          name: "cose",
          padding: 40,
          nodeRepulsion: () => 9500,
          idealEdgeLength: () => 125,
          animate: false,
        }).run();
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
      void node.offsetWidth; // restart crisp 240ms numeric tick
      node.classList.add("kpi-tick");
    }
  }

  function setMeter(id, pct) {
    const node = el(id);
    if (!node) return;
    const clamped = Math.max(0, Math.min(100, Number(pct) || 0));
    node.style.width = `${clamped.toFixed(1)}%`;
  }

  function makeAcctChip(label, cls = "") {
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
    const casesStr = String(state.cases.length);
    el("kpi-cases").textContent = casesStr;
    tickKpi("kpi-cases", casesStr, "cases");
    const c = state.selectedCase;
    const checkEl = el("kpi-check-sub");
    const gauge = el("risk-gauge-fill");
    if (!c) {
      el("kpi-source").textContent = "₹0";
      el("kpi-source-sub").textContent = "No active case";
      el("kpi-held").textContent = "₹0";
      el("kpi-held-sub").textContent = "Partial holds keep own funds usable";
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
      checkEl.textContent = "Check: source = held + withdrawn";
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
    el("kpi-source-sub").textContent = `Case #${c.id} · ${c.status}`;
    el("kpi-held").textContent = heldStr;
    el("kpi-held-sub").textContent = `${pct}% protected · own funds stay usable`;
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
      p.textContent = "No flagged cases yet — traffic looks calm.";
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
      title.textContent = `Case #${c.id} — ${c.suspectName || `Account #${c.suspectAccountId}`}`;
      const meta = document.createElement("div");
      meta.className = "case-item-meta";
      meta.textContent = `${c.status} · Score ${Number(c.riskScore).toFixed(2)} · Lost ${formatINR(c.withdrawnAmount)}`;
      left.append(title, meta);

      const amt = document.createElement("div");
      amt.className = "case-item-amt";
      amt.textContent = `${formatINR(c.heldAmount)} held`;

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

    el("case-title").textContent = `Case #${c.id}`;
    const badge = el("case-status-badge");
    badge.textContent = c.status;
    badge.className = "badge " + (c.status === "CLOSED" ? "badge-closed" : "badge-open");

    const consEl = el("case-conservation");
    const releasedAmt = Number(c.sourceAmount) - (Number(c.heldAmount) + Number(c.withdrawnAmount));
    if (releasedAmt > 0.01) {
      consEl.textContent =
        `source ${formatINR(c.sourceAmount)} = held ${formatINR(c.heldAmount)} + lost ${formatINR(c.withdrawnAmount)} + released ${formatINR(releasedAmt)}`;
      consEl.className = "conservation mono released";
    } else {
      consEl.textContent =
        `source ${formatINR(c.sourceAmount)} = held ${formatINR(c.heldAmount)} + lost ${formatINR(c.withdrawnAmount)}`;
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
    const counts = {
      all: allAccounts.length,
      frozen: allAccounts.filter((a) => a.status === "FROZEN").length,
      mule: allAccounts.filter((a) => a.role === "MULE").length,
      held: allAccounts.filter((a) => Number(a.heldAmount) > 0).length,
      victim: allAccounts.filter((a) => a.role === "VICTIM").length,
    };
    el("cnt-all").textContent = String(counts.all);
    el("cnt-frozen").textContent = String(counts.frozen);
    el("cnt-mule").textContent = String(counts.mule);
    el("cnt-held").textContent = String(counts.held);
    el("cnt-victim").textContent = String(counts.victim);

    const activeFilter = state.accountFilter;
    document.querySelectorAll(".filter-tab").forEach((tab) => {
      const isActive = tab.dataset.filter === activeFilter;
      tab.classList.toggle("active", isActive);
      tab.setAttribute("aria-selected", String(isActive));
    });

    const filtered = allAccounts.filter((acc) => {
      if (activeFilter === "frozen") return acc.status === "FROZEN";
      if (activeFilter === "mule") return acc.role === "MULE";
      if (activeFilter === "held") return Number(acc.heldAmount) > 0;
      if (activeFilter === "victim") return acc.role === "VICTIM";
      return true;
    });

    const tbody = el("case-accounts-body");
    tbody.replaceChildren();
    if (filtered.length === 0) {
      const emptyLabels = {
        frozen: "No frozen accounts in this case.",
        mule: "No mule accounts in this case.",
        held: "No accounts currently have held funds.",
        victim: "No victim accounts in this case.",
        all: "No accounts on this trail.",
      };
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 5;
      td.className = "muted-empty";
      td.textContent = emptyLabels[activeFilter] || emptyLabels.all;
      tr.appendChild(td);
      tbody.appendChild(tr);
      return;
    }

    const maxHeld = Math.max(1, ...filtered.map((a) => Number(a.heldAmount || 0)));
    for (const acc of filtered) {
      const tr = document.createElement("tr");
      let chipCls = "";
      if (acc.status === "FROZEN") { tr.className = "row-frozen"; chipCls = "chip-frozen"; }
      else if (acc.role === "VICTIM") { tr.className = "row-victim"; }
      else if (acc.role === "SUSPECT") { tr.className = "row-released"; chipCls = "chip-released"; }
      else if (Number(acc.heldAmount) > 0) { tr.className = "row-mule-held"; chipCls = "chip-mule"; }
      else { tr.className = "row-mule-clear"; }

      const tdName = document.createElement("td");
      tdName.appendChild(makeAcctChip(acc.name || `#${acc.id}`, chipCls));

      const tdRole = document.createElement("td");
      const rBadge = document.createElement("span");
      rBadge.className = "badge badge-" + String(acc.role || "mule").toLowerCase();
      rBadge.textContent = acc.role;
      tdRole.appendChild(rBadge);

      const tdStatus = document.createElement("td");
      const sBadge = document.createElement("span");
      sBadge.className = "badge " + (acc.status === "FROZEN" ? "badge-frozen" : "badge-active");
      sBadge.textContent = acc.status;
      tdStatus.appendChild(sBadge);

      const tdHeld = document.createElement("td");
      tdHeld.className = "num mono " + (Number(acc.heldAmount) === 0 ? "muted-text" : "");
      const heldVal = Number(acc.heldAmount || 0);
      if (heldVal > 0) {
        const wrap = document.createElement("span");
        wrap.className = "bar-cell";
        wrap.append(makeMiniBar((heldVal / maxHeld) * 100, acc.status === "FROZEN" ? "fill-high" : "fill-held"), document.createTextNode(formatINR(heldVal)));
        tdHeld.appendChild(wrap);
      } else {
        tdHeld.textContent = formatINR(0);
      }

      const tdAct = document.createElement("td");
      tdAct.className = "num";
      if (acc.role !== "VICTIM" && (Number(acc.heldAmount) > 0 || acc.status === "FROZEN")) {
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

  function renderFeed() {
    el("feed-sub").textContent = `${state.transactions.length} transactions loaded · newest first`;
    const tbody = el("feed-body");
    tbody.replaceChildren();

    if (state.transactions.length === 0) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 8;
      td.className = "muted-empty";
      td.textContent = "No transactions yet.";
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
      if (state.freshTxIds.has(tx.id)) tr.className = "tx-fresh";
      const score = tx.riskScore == null ? null : Number(tx.riskScore);
      const high = score != null && score >= 0.80;
      const mid = score != null && score >= 0.40 && score < 0.80;
      const isCashOut = tx.type === "WITHDRAWAL" || tx.to == null;

      const tdId = document.createElement("td");
      tdId.className = "mono muted-text";
      tdId.textContent = `#${tx.id}`;

      const tdTime = document.createElement("td");
      tdTime.className = "mono muted-text";
      tdTime.textContent = formatTime(tx.createdAt);

      const tdFrom = document.createElement("td");
      tdFrom.appendChild(makeAcctChip(tx.fromName || `#${tx.from}`, high ? "chip-frozen" : ""));

      const tdTo = document.createElement("td");
      const arrow = document.createElement("span");
      arrow.className = "dir-arrow";
      arrow.textContent = "→";
      const toNode = makeAcctChip(isCashOut ? "CASH OUT" : (tx.toName || `#${tx.to}`), isCashOut ? "chip-cash" : (tx.status === "BLOCKED" ? "chip-frozen" : ""));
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

      const tdModel = document.createElement("td");
      const modelScore = (state.modelScores || {})[tx.id];
      tdModel.className = "num mono muted-text";
      tdModel.textContent = modelScore == null ? "—" : Number(modelScore).toFixed(2);
      tr.append(tdId, tdTime, tdFrom, tdTo, tdType, tdAmt, tdStatus, tdScore, tdModel);
      tbody.appendChild(tr);
    }
  }

  async function refreshSelectedCase() {
    if (state.selectedCaseId == null) {
      state.selectedCase = null;
      renderCaseDetail();
      return;
    }
    try {
      state.selectedCase = await apiFetch(`/api/cases/${state.selectedCaseId}`);
      renderCaseDetail();
    } catch {
      state.selectedCase = null;
      renderCaseDetail();
    }
  }

  function showServices(status) {
    state.modelScores = status.model.scores;
    const db = status.database;
    el("svc-db").textContent = `Connected · ${db.accounts} accounts · ${db.transactions} transactions · ${db.cases} cases`;
    const busiest = [...status.redis.accounts].sort((a, b) => b.transfersOut - a.transfersOut).slice(0, 3)
      .filter((a) => a.transfersOut > 0)
      .map((a) => `${a.name}: ${a.transfersOut} out to ${a.receivers}`);
    el("svc-redis").textContent = status.redis.redis !== "UP" ? "Down"
      : `Connected · ${busiest.length ? busiest.join(" · ") : "no transfers yet"}`;
    el("svc-model").textContent = status.model.up
      ? `Connected · ${Object.keys(status.model.scores).length} transfers scored (the rule decides)`
      : "Not running · the rule still decides";
  }

  async function pollOnce() {
    if (state.polling) return;
    state.polling = true;
    try {
      const [newTxs, cases, status] = await Promise.all([
        apiFetch(`/api/transactions?afterId=${state.afterId}`),
        apiFetch("/api/cases"),
        apiFetch("/api/status"),
      ]);
      // the data was replaced elsewhere: forget what is on screen and load it again
      if (state.resetAt && state.resetAt !== status.resetAt) {
        state.resetAt = status.resetAt;
        clearView();
        return;
      }
      state.resetAt = status.resetAt;
      showServices(status);

      if (Array.isArray(newTxs) && newTxs.length > 0) {
        const exp = Date.now() + 950;
        for (const tx of newTxs) {
          if (!state.txById.has(tx.id)) {
            state.txById.add(tx.id);
            state.transactions.push(tx);
            if (state.initialLoadDone) state.freshTxIds.set(tx.id, exp);
          }
          if (tx.id > state.afterId) state.afterId = tx.id;
        }
      }
      state.initialLoadDone = true;
      if (Array.isArray(cases)) {
        state.cases = cases;
        // jump to a case the moment it appears; the user can still pick another
        const newest = cases.reduce((max, c) => Math.max(max, c.id), 0);
        if (newest > (state.newestCaseId || 0)) state.selectedCaseId = newest;
        state.newestCaseId = newest;
        if (state.cases.length === 0) {
          state.selectedCaseId = null;
          state.selectedCase = null;
        } else if (state.selectedCaseId == null || !state.cases.some((c) => c.id === state.selectedCaseId)) {
          state.selectedCaseId = state.cases[0].id;
        }
        // Automatically focus the first newly flagged case once (user can toggle freely afterwards)
        if (state.selectedCaseId != null && state.autoSwitchedCaseId !== state.selectedCaseId) {
          state.autoSwitchedCaseId = state.selectedCaseId;
          state.viewMode = "case";
          syncViewToggle();
        }
      }

      if (state.selectedCaseId != null) {
        await refreshSelectedCase();
      } else {
        renderCaseDetail();
      }

      renderCasesList();
      renderKpis();
      renderFeed();
      renderGraph();
      setPollStatus("live", "Live · 2s");
    } catch {
      setPollStatus("err", "Backend offline");
    } finally {
      state.polling = false;
    }
  }

  async function handleStart() {
    try {
      await apiFetch("/api/simulator/start", { method: "POST" });
      showToast("Normal traffic started.", "ok");
      await pollOnce();
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  async function handleScam() {
    try {
      await apiFetch("/api/simulator/scam", { method: "POST" });
      showToast("Scam scenario triggered — watching the trail…", "ok");
      setTimeout(pollOnce, 350);
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  function clearView() {
    state.afterId = 0;
    state.transactions = [];
    state.txById.clear();
    state.cases = [];
    state.selectedCaseId = null;
    state.selectedCase = null;
    state.autoSwitchedCaseId = null;
    state.viewMode = "all";
    state.accountFilter = "all";
    state.layoutSig = "";
    syncViewToggle();
    el("case-report-text").classList.add("hidden");
    el("case-report-text").textContent = "";
    renderCasesList();
    renderCaseDetail();
    renderKpis();
    renderFeed();
    renderGraph();
  }

  async function handleReset() {
    try {
      await apiFetch("/api/simulator/reset", { method: "POST" });
      clearView();
      showToast("Demo data reset.", "ok");
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  function openReleaseModal(caseId, acc) {
    state.pendingRelease = { caseId, accountId: acc.id, name: acc.name || `#${acc.id}` };
    const isSuspect = acc.role === "SUSPECT" && acc.status === "FROZEN";
    el("release-modal-title").textContent = isSuspect
      ? `Unfreeze & release ${state.pendingRelease.name}?`
      : `Release hold on ${state.pendingRelease.name}?`;
    el("release-modal-summary").textContent = isSuspect
      ? `This will lift the ${formatINR(acc.heldAmount)} hold and set ${state.pendingRelease.name} back to ACTIVE so transfers can resume (if not suspect in another open case).`
      : `This will release the ${formatINR(acc.heldAmount)} partial hold on ${state.pendingRelease.name} (${acc.role}) in Case #${caseId}.`;
    el("release-modal").classList.remove("hidden");
  }

  function closeReleaseModal() {
    state.pendingRelease = null;
    el("release-modal").classList.add("hidden");
  }

  async function confirmRelease() {
    if (!state.pendingRelease) return;
    const { caseId, accountId, name } = state.pendingRelease;
    const btn = el("release-confirm");
    btn.disabled = true;
    try {
      const updated = await apiFetch(`/api/cases/${caseId}/release`, {
        method: "POST",
        body: JSON.stringify({ accountId }),
      });
      closeReleaseModal();
      state.selectedCase = updated;
      renderCaseDetail();
      renderKpis();
      renderGraph();
      showToast(`Released hold on ${name}.`, "ok");
      await pollOnce();
    } catch (err) {
      showToast(err.message || "Release endpoint unavailable.", "error");
    } finally {
      btn.disabled = false;
    }
  }

  async function handleReport() {
    if (!state.selectedCaseId) return;
    const btn = el("btn-report");
    btn.disabled = true;
    try {
      const res = await apiFetch(`/api/cases/${state.selectedCaseId}/report`, { method: "POST" });
      const reportEl = el("case-report-text");
      reportEl.textContent = (res && res.report) || "Empty report returned.";
      reportEl.classList.remove("hidden");
      showToast("Case report generated.", "ok");
    } catch (err) {
      showToast(err.message || "Report endpoint unavailable yet.", "error");
    } finally {
      btn.disabled = false;
    }
  }

  function wireControls() {
    el("btn-start").addEventListener("click", handleStart);
    el("btn-scam").addEventListener("click", handleScam);
    el("btn-reset").addEventListener("click", handleReset);
    el("btn-report").addEventListener("click", handleReport);

    el("btn-view-all").addEventListener("click", () => {
      state.viewMode = "all";
      syncViewToggle();
      renderGraph();
    });
    el("btn-view-case").addEventListener("click", () => {
      state.viewMode = "case";
      syncViewToggle();
      renderGraph();
    });
    el("btn-fit").addEventListener("click", () => {
      if (state.cy) state.cy.fit(undefined, 40);
    });
    document.querySelectorAll(".filter-tab").forEach((tab) => {
      tab.addEventListener("click", () => {
        state.accountFilter = tab.dataset.filter || "all";
        renderCaseDetail();
      });
    });

    el("release-cancel").addEventListener("click", closeReleaseModal);
    el("release-modal-close").addEventListener("click", closeReleaseModal);
    el("release-confirm").addEventListener("click", confirmRelease);
    el("release-modal").addEventListener("click", (e) => {
      if (e.target.id === "release-modal") closeReleaseModal();
    });
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && !el("release-modal").classList.contains("hidden")) {
        closeReleaseModal();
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
    pollOnce();
    setInterval(pollOnce, POLL_MS);
  });
})();
