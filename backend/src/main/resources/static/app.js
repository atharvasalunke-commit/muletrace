/* MuleTrace Dashboard — Warm White & Beige Editorial Ledger (DESIGN.md)
 * Supports RBAC Sign-In (HTTP Basic in memory only), 3-Step Rollout Modes (SHADOW/COPILOT/AUTO_HOLD),
 * Maker-Checker Release Approvals, Allowlist, Immutable Audit Log, and live Redis telemetry.
 */
(() => {
  const POLL_MS = 2000;
  const MAX_FEED_ROWS = 60;
  const CASH_NODE_ID = "CASH_OUT";

  const MODE_HINTS = {
    SHADOW: "Shadow mode: logs alerts without freezing or holding ₹1",
    COPILOT: "Co-pilot mode: waits for analyst 'Approve Hold' click",
    AUTO_HOLD: "Auto-places temporary partial holds on flagged trails",
  };

  // DEMO ONLY quick-fill passwords (override MULETRACE_*_PASSWORD in production)
  const DEMO_PASSWORDS = {
    viewer: "viewer-demo",
    maker: "maker-demo",
    checker: "checker-demo",
    admin: "admin-demo",
  };

  const state = {
    authHeader: null,
    user: null, // { username, roles: [...] }
    afterId: 0,
    transactions: [],
    txById: new Set(),
    cases: [],
    selectedCaseId: null,
    selectedCase: null,
    viewMode: "all",
    autoSwitchedCaseId: null,
    accountFilter: "all",
    consoleTab: "transfers",
    rolloutMode: "AUTO_HOLD",
    approvals: [],
    allowlist: [],
    auditLogs: [],
    systemStatus: null,
    polling: false,
    cy: null,
    toastTimer: null,
    layoutSig: "",
    pendingRelease: null,
    parsedTransfers: [],
    parsedCsv: "",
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
  const hasRole = (role) => Boolean(state.user && (state.user.roles || []).includes("ROLE_" + role));
  const isMaker = () => hasRole("MAKER") || hasRole("ADMIN");
  const isChecker = () => hasRole("CHECKER") || hasRole("ADMIN");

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

  function setAuthTab(tab) {
    const isReg = tab === "register";
    el("login-title").textContent = isReg ? "Create Analyst Account" : "Analyst Sign In";
    el("auth-tab-signin").classList.toggle("active", !isReg);
    el("auth-tab-signin").setAttribute("aria-selected", String(!isReg));
    el("auth-tab-register").classList.toggle("active", isReg);
    el("auth-tab-register").setAttribute("aria-selected", String(isReg));
    el("login-form").classList.toggle("hidden", isReg);
    el("register-form").classList.toggle("hidden", !isReg);
    el("login-error").classList.add("hidden");
    el("reg-error").classList.add("hidden");
  }

  function fillDemoRole(role) {
    const pass = DEMO_PASSWORDS[role];
    if (!pass) return;
    el("login-user").value = role;
    el("login-pass").value = pass;
    el("login-pass-hint").textContent = `(demo default for ${role})`;
    document.querySelectorAll("[data-user]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.user === role);
    });
  }

  function openLoginModal(errMsg = "") {
    setAuthTab("signin");
    const modal = el("login-modal");
    modal.classList.remove("hidden");
    const errEl = el("login-error");
    if (errMsg) {
      errEl.textContent = errMsg;
      errEl.classList.remove("hidden");
    } else {
      errEl.classList.add("hidden");
    }
  }

  function closeLoginModal() {
    el("login-modal").classList.add("hidden");
    el("login-error").classList.add("hidden");
    el("reg-error").classList.add("hidden");
  }

  function syncUserUI() {
    const badge = el("user-badge");
    const logoutBtn = el("btn-logout");
    if (!state.user) {
      badge.classList.add("hidden");
      logoutBtn.classList.add("hidden");
      return;
    }
    const shortRole = hasRole("ADMIN") ? "ADMIN" : hasRole("CHECKER") ? "CHECKER" : hasRole("MAKER") ? "MAKER" : "VIEWER";
    badge.textContent = `${state.user.username} · ${shortRole}`;
    badge.classList.remove("hidden");
    logoutBtn.classList.remove("hidden");

    const canWrite = isMaker() || isChecker();
    el("btn-start").disabled = !canWrite;
    el("btn-scam").disabled = !canWrite;
    el("btn-reset").disabled = !canWrite;
    document.querySelectorAll("[data-mode]").forEach((btn) => {
      btn.disabled = !isChecker();
    });
  }

  async function apiFetch(path, options = {}) {
    const headers = { ...(options.headers || {}) };
    if (options.body) headers["Content-Type"] = "application/json";
    if (state.authHeader) headers["Authorization"] = state.authHeader;

    const res = await fetch(path, { ...options, headers });
    if (res.status === 401) {
      state.user = null;
      state.authHeader = null;
      syncUserUI();
      setPollStatus("idle", "Sign in");
      openLoginModal(options.fromLogin ? "Invalid username or password." : "Please sign in to continue.");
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

  function syncViewToggle() {
    el("btn-view-all").classList.toggle("active", state.viewMode === "all");
    el("btn-view-case").classList.toggle("active", state.viewMode === "case");
  }

  function syncRolloutUI() {
    document.querySelectorAll("[data-mode]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.mode === state.rolloutMode);
    });
    el("mode-hint").textContent = MODE_HINTS[state.rolloutMode] || "";
  }

  function syncInfraUI() {
    const s = state.systemStatus;
    if (!s) return;
    if (s.rolloutMode) {
      state.rolloutMode = s.rolloutMode;
      syncRolloutUI();
    }
    const rUp = s.redisStatus === "UP";
    el("redis-dot").className = "dot " + (rUp ? "dot-live" : "dot-err");
    el("redis-label").textContent = `Redis: ${s.redisStatus || "—"}`;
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
        { selector: 'node[role="VICTIM"]', style: { "background-color": "#FFFFFF", "border-color": "#575049", "border-width": 2.5, "width": 68, "height": 68 } },
        { selector: 'node[role="SUSPECT_RELEASED"]', style: { "background-color": "#ECFDF3", "border-color": "#067647", "border-width": 2.5, "color": "#054F31", "width": 78, "height": 78 } },
        { selector: 'node[role="SUSPECT"]', style: { "background-color": "#FEF2F2", "border-color": "#B42318", "border-width": 3, "color": "#7A1912", "width": 84, "height": 84 } },
        { selector: 'node[role="MULE_HELD"]', style: { "background-color": "#FFFBEB", "border-color": "#B45309", "border-width": 2.5, "color": "#78350F", "width": 80, "height": 80 } },
        { selector: 'node[role="MULE_CLEAR"]', style: { "background-color": "#F2ECE1", "border-color": "#8A7F72", "border-style": "dashed", "border-width": 2, "color": "#575049", "width": 68, "height": 68 } },
        { selector: 'node[role="BLOCKED_TARGET"]', style: { "background-color": "#FFFFFF", "border-color": "#A3988A", "border-width": 2, "color": "#575049", "width": 62, "height": 62 } },
        { selector: 'node[role="CASH_OUT"]', style: { "shape": "diamond", "background-color": "#FFFFFF", "border-color": "#1C1917", "border-width": 2.5, "color": "#1C1917", "font-size": 9.5, "width": 88, "height": 60 } },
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
        { selector: 'edge[kind="WITHDRAWAL"]', style: { "width": 2.2, "line-color": "#1C1917", "target-arrow-color": "#1C1917", "color": "#1C1917", "line-style": "dashed", "line-dash-pattern": [5, 5], "text-border-color": "#575049" } },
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
      if (accInfo.role === "SUSPECT") return accInfo.status === "FROZEN" ? "SUSPECT" : "SUSPECT_RELEASED";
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
      const role = buildNodeRole(info, isBlockedTarget);
      let label = displayName;
      if (info && info.role === "VICTIM") label += "\nACTIVE";
      else if (info && info.role === "SUSPECT") {
        label += info.status === "FROZEN" ? `\nFROZEN\n${formatINR(info.heldAmount)}` : "\nACTIVE\nReleased";
      } else if (info && info.role === "MULE") {
        label += Number(info.heldAmount) > 0 ? `\nHeld ${formatINR(info.heldAmount)}` : "\n₹0 held";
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

    const totalElements = nodesMap.size + edgesList.length;
    el("graph-empty").classList.toggle("hidden", totalElements > 0);
    el("graph-sub").textContent = useCaseOnly
      ? `Case #${caseDetail.id} trail · ${nodesMap.size} accounts · ${completedCount} completed · ${blockedCount} blocked`
      : totalElements === 0
        ? "Waiting for transfers…"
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
    if (c.status === "SHADOW_ALERT" || c.status === "PENDING_APPROVAL") {
      checkEl.textContent = c.status === "SHADOW_ALERT" ? "Shadow mode: alert logged, ₹0 held" : "Co-pilot: awaiting Approve Hold";
      checkEl.className = "kpi-sub mono check-released";
    } else if (Math.abs(diff) < 0.01) {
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
    badge.className = "badge " + (
      c.status === "CLOSED" ? "badge-closed"
        : c.status === "SHADOW_ALERT" ? "badge-shadow_alert"
        : c.status === "PENDING_APPROVAL" ? "badge-pending_approval"
        : "badge-open"
    );

    const banner = el("copilot-banner");
    const canApproveHold = (c.status === "PENDING_APPROVAL" || c.status === "SHADOW_ALERT") && (isMaker() || isChecker());
    banner.classList.toggle("hidden", c.status !== "PENDING_APPROVAL" && c.status !== "SHADOW_ALERT");
    el("copilot-text").textContent = c.status === "SHADOW_ALERT"
      ? "Shadow alert only — no funds were frozen or held."
      : "Co-pilot mode — review the trail, then approve freeze & partial holds.";
    el("btn-approve-hold").disabled = !canApproveHold;

    const consEl = el("case-conservation");
    const releasedAmt = Number(c.sourceAmount) - (Number(c.heldAmount) + Number(c.withdrawnAmount));
    if (c.status === "SHADOW_ALERT" || c.status === "PENDING_APPROVAL") {
      consEl.textContent = `source ${formatINR(c.sourceAmount)} · lost ${formatINR(c.withdrawnAmount)} · ₹0 held (${c.status})`;
      consEl.className = "conservation mono released";
    } else if (releasedAmt > 0.01) {
      consEl.textContent = `source ${formatINR(c.sourceAmount)} = held ${formatINR(c.heldAmount)} + lost ${formatINR(c.withdrawnAmount)} + released ${formatINR(releasedAmt)}`;
      consEl.className = "conservation mono released";
    } else {
      consEl.textContent = `source ${formatINR(c.sourceAmount)} = held ${formatINR(c.heldAmount)} + lost ${formatINR(c.withdrawnAmount)}`;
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
    el("cnt-frozen").textContent = String(allAccounts.filter((a) => a.status === "FROZEN").length);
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
      if (activeFilter === "frozen") return acc.status === "FROZEN";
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
      if (acc.role !== "VICTIM" && (Number(acc.heldAmount) > 0 || acc.status === "FROZEN") && (isMaker() || isChecker())) {
        const relBtn = document.createElement("button");
        relBtn.type = "button";
        relBtn.className = "btn btn-release";
        relBtn.textContent = isChecker() ? "Release" : "Request";
        relBtn.addEventListener("click", () => openReleaseModal(c.id, acc, isChecker() ? "direct" : "request"));
        tdAct.appendChild(relBtn);
      }

      tr.append(tdName, tdRole, tdStatus, tdHeld, tdAct);
      tbody.appendChild(tr);
    }
  }

  function renderConsoleTabs() {
    el("cnt-tx").textContent = String(state.transactions.length);
    const pendingCount = state.approvals.filter((a) => a.status === "PENDING").length;
    el("cnt-approvals").textContent = String(pendingCount);
    el("cnt-allowlist").textContent = String(state.allowlist.length);
    el("cnt-audit").textContent = String(state.auditLogs.length);

    document.querySelectorAll(".console-tabs .filter-tab").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.tab === state.consoleTab);
    });
    ["transfers", "approvals", "allowlist", "import", "db", "audit"].forEach((name) => {
      el("tab-" + name).classList.toggle("hidden", state.consoleTab !== name);
    });

    const subs = {
      transfers: `${state.transactions.length} transactions loaded · newest first`,
      approvals: `${pendingCount} pending Maker-Checker requests`,
      allowlist: `${state.allowlist.length} verified employers/merchants skipped on salary day`,
      import: "Convert plain English or messy CSV via Gemini LLM into live transfers",
      db: "Inspect live MySQL tables, test external MySQL connections, or replay real IBM data",
      audit: `Immutable MySQL append-only trail · ${state.auditLogs.length} recent events`,
    };
    el("console-sub").textContent = subs[state.consoleTab] || "";
  }

  function renderFeed() {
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
      tr.append(tdId, tdTime, tdFrom, tdTo, tdType, tdAmt, tdStatus, tdScore);
      tbody.appendChild(tr);
    }
  }

  function renderApprovals() {
    const tbody = el("approvals-body");
    tbody.replaceChildren();
    if (state.approvals.length === 0) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 8;
      td.className = "muted-empty";
      td.textContent = "No Maker-Checker release requests yet.";
      tr.appendChild(td);
      tbody.appendChild(tr);
      return;
    }
    for (const r of state.approvals) {
      const tr = document.createElement("tr");
      const cols = [
        ["mono", `#${r.id}`],
        ["mono", `#${r.caseId}`],
        ["mono", `#${r.accountId}`],
        ["acct-name", r.requestedBy],
        ["muted-text", r.approvedBy || "—"],
        ["", r.reason || "—"],
      ];
      cols.forEach(([cls, txt]) => {
        const td = document.createElement("td");
        td.className = cls;
        td.textContent = txt;
        tr.appendChild(td);
      });
      const tdSt = document.createElement("td");
      const st = document.createElement("span");
      st.className = "badge badge-" + String(r.status).toLowerCase();
      st.textContent = r.status;
      tdSt.appendChild(st);
      const tdAct = document.createElement("td");
      tdAct.className = "num";
      if (r.status === "PENDING" && isChecker()) {
        const pair = document.createElement("span");
        pair.className = "act-pair";
        const appBtn = document.createElement("button");
        appBtn.type = "button";
        appBtn.className = "btn btn-release";
        appBtn.textContent = "Approve";
        appBtn.disabled = state.user && state.user.username.toLowerCase() === String(r.requestedBy).toLowerCase();
        appBtn.title = appBtn.disabled ? "Maker cannot approve their own request" : "Approve release";
        appBtn.addEventListener("click", () => decideApproval(r.caseId, r.id, "approve"));
        const rejBtn = document.createElement("button");
        rejBtn.type = "button";
        rejBtn.className = "btn btn-release btn-reject";
        rejBtn.textContent = "Reject";
        rejBtn.addEventListener("click", () => decideApproval(r.caseId, r.id, "reject"));
        pair.append(appBtn, rejBtn);
        tdAct.appendChild(pair);
      }
      tr.append(tdSt, tdAct);
      tbody.appendChild(tr);
    }
  }

  function renderAllowlist() {
    const tbody = el("allowlist-body");
    tbody.replaceChildren();
    el("allowlist-form").classList.toggle("hidden", !(isMaker() || isChecker()));
    if (state.allowlist.length === 0) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 5;
      td.className = "muted-empty";
      td.textContent = "No allowlisted employers or merchants yet.";
      tr.appendChild(td);
      tbody.appendChild(tr);
      return;
    }
    for (const a of state.allowlist) {
      const tr = document.createElement("tr");
      [["mono", `#${a.accountId}`], ["", a.reason], ["acct-name", a.addedBy], ["mono muted-text", formatTime(a.createdAt)]].forEach(([cls, txt]) => {
        const td = document.createElement("td");
        td.className = cls;
        td.textContent = txt;
        tr.appendChild(td);
      });
      const tdAct = document.createElement("td");
      tdAct.className = "num";
      if (isMaker() || isChecker()) {
        const rm = document.createElement("button");
        rm.type = "button";
        rm.className = "btn btn-release btn-reject";
        rm.textContent = "Remove";
        rm.addEventListener("click", () => removeAllowlist(a.accountId));
        tdAct.appendChild(rm);
      }
      tr.appendChild(tdAct);
      tbody.appendChild(tr);
    }
  }

  function renderAudit() {
    const tbody = el("audit-body");
    tbody.replaceChildren();
    if (state.auditLogs.length === 0) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 7;
      td.className = "muted-empty";
      td.textContent = "No audit events yet.";
      tr.appendChild(td);
      tbody.appendChild(tr);
      return;
    }
    for (const l of state.auditLogs) {
      const tr = document.createElement("tr");
      [
        ["mono", `#${l.id}`],
        ["mono muted-text", formatTime(l.createdAt)],
        ["type-label", l.eventType],
        ["acct-name", l.actor],
        ["mono", l.caseId ? `#${l.caseId}` : "—"],
        ["mono", l.accountId ? `#${l.accountId}` : "—"],
        ["", l.details],
      ].forEach(([cls, txt]) => {
        const td = document.createElement("td");
        td.className = cls;
        td.textContent = txt;
        tr.appendChild(td);
      });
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
    } catch (err) {
      if (err.status !== 401) {
        state.selectedCase = null;
        renderCaseDetail();
      }
    }
  }

  async function pollOnce() {
    if (state.polling || !state.authHeader) return;
    state.polling = true;
    try {
      const [newTxs, cases, approvals, allowlist, auditLogs, sys] = await Promise.all([
        apiFetch(`/api/transactions?afterId=${state.afterId}`),
        apiFetch("/api/cases"),
        apiFetch("/api/release-requests").catch(() => []),
        apiFetch("/api/allowlist").catch(() => []),
        apiFetch("/api/audit-logs").catch(() => []),
        apiFetch("/api/system/status").catch(() => null),
      ]);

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
      if (Array.isArray(approvals)) state.approvals = approvals;
      if (Array.isArray(allowlist)) state.allowlist = allowlist;
      if (Array.isArray(auditLogs)) state.auditLogs = auditLogs;
      if (sys) state.systemStatus = sys;

      if (state.selectedCaseId != null) await refreshSelectedCase();
      else renderCaseDetail();

      syncInfraUI();
      renderCasesList();
      renderKpis();
      renderFeed();
      renderApprovals();
      renderAllowlist();
      renderAudit();
      renderConsoleTabs();
      renderGraph();
      setPollStatus("live", "Live · 2s");
    } catch (err) {
      if (err.status !== 401) setPollStatus("err", "Backend offline");
    } finally {
      state.polling = false;
    }
  }

  async function handleLogin(e) {
    e.preventDefault();
    const username = el("login-user").value.trim();
    const password = el("login-pass").value;
    state.authHeader = "Basic " + btoa(username + ":" + password);
    try {
      const me = await apiFetch("/api/auth/me", { fromLogin: true });
      state.user = me;
      syncUserUI();
      closeLoginModal();
      el("login-pass").value = "";
      el("login-pass-hint").textContent = "(click a demo role chip to fill)";
      showToast(`Signed in as ${me.username}.`, "ok");
      await pollOnce();
    } catch {
      // handled in apiFetch
    }
  }

  async function handleRegister(e) {
    e.preventDefault();
    const errEl = el("reg-error");
    const btn = el("reg-submit");
    const username = el("reg-user").value.trim().toLowerCase();
    const password = el("reg-pass").value;
    const role = el("reg-role").value;
    errEl.classList.add("hidden");
    btn.disabled = true;
    try {
      const res = await fetch("/api/auth/register", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ username, password, role }),
      });
      const text = await res.text();
      let data = null;
      if (text) {
        try { data = JSON.parse(text); } catch { data = null; }
      }
      if (!res.ok) {
        errEl.textContent = (data && data.error) || `Registration failed (${res.status})`;
        errEl.classList.remove("hidden");
        return;
      }
      state.authHeader = "Basic " + btoa(username + ":" + password);
      const me = await apiFetch("/api/auth/me", { fromLogin: true });
      state.user = me;
      syncUserUI();
      closeLoginModal();
      el("reg-user").value = "";
      el("reg-pass").value = "";
      showToast(`Account created & signed in as ${me.username}.`, "ok");
      await pollOnce();
    } catch (err) {
      errEl.textContent = err.message || "Registration failed.";
      errEl.classList.remove("hidden");
    } finally {
      btn.disabled = false;
    }
  }

  function handleLogout() {
    state.authHeader = null;
    state.user = null;
    syncUserUI();
    el("login-pass").value = "";
    el("login-pass-hint").textContent = "(click a demo role chip to fill)";
    document.querySelectorAll("[data-user]").forEach((btn) => btn.classList.remove("active"));
    setPollStatus("idle", "Sign in");
    openLoginModal();
  }

  function openReleaseModal(caseId, acc, mode) {
    state.pendingRelease = { caseId, accountId: acc.id, name: acc.name || `#${acc.id}`, mode };
    const isSuspect = acc.role === "SUSPECT" && acc.status === "FROZEN";
    el("release-modal-title").textContent = mode === "request"
      ? `Request release for ${state.pendingRelease.name}?`
      : isSuspect ? `Unfreeze & release ${state.pendingRelease.name}?` : `Release hold on ${state.pendingRelease.name}?`;
    el("release-modal-summary").textContent = mode === "request"
      ? `Submits a Maker-Checker release request for ${state.pendingRelease.name} (${formatINR(acc.heldAmount)} held). A different CHECKER must approve it.`
      : `Lifts the ${formatINR(acc.heldAmount)} hold on ${state.pendingRelease.name} (${acc.role}) and logs it in the immutable audit trail.`;
    el("release-reason-wrap").classList.toggle("hidden", mode !== "request");
    el("release-reason").value = "";
    el("release-confirm").textContent = mode === "request" ? "Submit Request" : "Confirm Release";
    el("release-modal").classList.remove("hidden");
  }

  function closeReleaseModal() {
    state.pendingRelease = null;
    el("release-modal").classList.add("hidden");
  }

  async function confirmRelease() {
    if (!state.pendingRelease) return;
    const { caseId, accountId, name, mode } = state.pendingRelease;
    const btn = el("release-confirm");
    btn.disabled = true;
    try {
      if (mode === "request") {
        const reason = el("release-reason").value.trim() || "Verified legitimate activity";
        await apiFetch(`/api/cases/${caseId}/release-requests`, {
          method: "POST",
          body: JSON.stringify({ accountId, reason }),
        });
        showToast(`Release request submitted for ${name} (awaiting Checker).`, "ok");
      } else {
        const updated = await apiFetch(`/api/cases/${caseId}/release`, {
          method: "POST",
          body: JSON.stringify({ accountId }),
        });
        state.selectedCase = updated;
        showToast(`Released hold on ${name}.`, "ok");
      }
      closeReleaseModal();
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    } finally {
      btn.disabled = false;
    }
  }

  async function decideApproval(caseId, reqId, action) {
    try {
      await apiFetch(`/api/cases/${caseId}/release-requests/${reqId}/${action}`, { method: "POST" });
      showToast(`Request #${reqId} ${action}d.`, "ok");
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    }
  }

  async function setRolloutMode(mode) {
    try {
      const res = await apiFetch("/api/settings/rollout-mode", {
        method: "PUT",
        body: JSON.stringify({ mode }),
      });
      state.rolloutMode = res.mode;
      syncRolloutUI();
      showToast(`Rollout mode set to ${res.mode}.`, "ok");
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    }
  }

  async function approveHold() {
    if (!state.selectedCaseId) return;
    try {
      await apiFetch(`/api/cases/${state.selectedCaseId}/approve-hold`, { method: "POST" });
      showToast(`Freeze & partial holds approved for Case #${state.selectedCaseId}.`, "ok");
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    }
  }

  async function addAllowlist(e) {
    e.preventDefault();
    const accountId = Number(el("allowlist-account").value);
    const reason = el("allowlist-reason").value.trim();
    if (!accountId || !reason) return;
    try {
      await apiFetch("/api/allowlist", {
        method: "POST",
        body: JSON.stringify({ accountId, reason }),
      });
      el("allowlist-account").value = "";
      el("allowlist-reason").value = "";
      showToast(`Account #${accountId} allowlisted.`, "ok");
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    }
  }

  async function removeAllowlist(accountId) {
    try {
      await apiFetch(`/api/allowlist/${accountId}`, { method: "DELETE" });
      showToast(`Removed #${accountId} from allowlist.`, "ok");
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    }
  }

  async function parseImportText() {
    const text = el("import-input").value.trim();
    if (!text) {
      showToast("Paste a CSV or plain-English scenario first.", "error");
      return;
    }
    const btn = el("btn-import-parse");
    btn.disabled = true;
    try {
      const res = await apiFetch("/api/import/parse", {
        method: "POST",
        body: JSON.stringify({ text }),
      });
      state.parsedCsv = res.csv || "";
      state.parsedTransfers = Array.isArray(res.transfers) ? res.transfers : [];
      el("import-output").value = state.parsedCsv;
      const srcBadge = el("import-source-badge");
      srcBadge.textContent = res.source || "parser";
      srcBadge.classList.remove("hidden");

      const warnEl = el("import-warnings");
      if (res.warnings && res.warnings.length > 0) {
        warnEl.textContent = res.warnings.join(" · ");
        warnEl.classList.remove("hidden");
      } else {
        warnEl.classList.add("hidden");
      }
      const ready = state.parsedTransfers.length > 0;
      el("btn-import-download").disabled = !ready;
      el("btn-import-stream").disabled = !ready;
      el("import-status").textContent = ready
        ? `Ready: ${state.parsedTransfers.length} valid transfer(s) parsed.`
        : "No valid transfer rows found — check account names/IDs (1–31) and amounts.";
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    } finally {
      btn.disabled = false;
    }
  }

  function downloadParsedCsv() {
    if (!state.parsedCsv) return;
    const blob = new Blob([state.parsedCsv], { type: "text/csv;charset=utf-8" });
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = "muletrace-transfers.csv";
    a.click();
    URL.revokeObjectURL(a.href);
  }

  async function streamParsedTransfers() {
    if (!state.parsedTransfers.length) return;
    const btn = el("btn-import-stream");
    btn.disabled = true;
    const batchId = Date.now();
    try {
      for (let i = 0; i < state.parsedTransfers.length; i++) {
        const tx = state.parsedTransfers[i];
        el("import-status").textContent = `Streaming ${i + 1} / ${state.parsedTransfers.length}…`;
        await apiFetch("/api/transfers", {
          method: "POST",
          headers: { "Idempotency-Key": `import-${batchId}-${i + 1}` },
          body: JSON.stringify(tx),
        });
        await pollOnce();
        if (i + 1 < state.parsedTransfers.length) {
          await new Promise((r) => setTimeout(r, 600));
        }
      }
      el("import-status").textContent = `Streamed ${state.parsedTransfers.length} transfer(s) live into MuleTrace!`;
      showToast(`Streamed ${state.parsedTransfers.length} transfer(s) live.`, "ok");
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    } finally {
      btn.disabled = state.parsedTransfers.length === 0;
    }
  }

  // Real labeled USD fan-out cluster extracted from IBM HI-Small_Trans.csv (024515/80EBB2100, ratio 0.78)
  const IBM_CLUSTER = [
    { from: 1, to: 2, amount: 64122.39, type: "TRANSFER" },
    { from: 2, to: 3, amount: 9395.67, type: "TRANSFER" },
    { from: 2, to: 4, amount: 10052.40, type: "TRANSFER" },
    { from: 2, to: 5, amount: 2393.18, type: "TRANSFER" },
    { from: 2, to: 6, amount: 4777.85, type: "TRANSFER" },
    { from: 2, to: 7, amount: 9548.06, type: "TRANSFER" },
    { from: 2, to: 8, amount: 13669.06, type: "TRANSFER" },
  ];

  async function refreshDbOverview() {
    try {
      const ov = await apiFetch("/api/db/overview");
      el("db-url").textContent = `${ov.engine} · ${ov.url}`;
      const wrap = el("db-counts");
      wrap.replaceChildren();
      for (const [tbl, cnt] of Object.entries(ov.counts || {})) {
        const chip = document.createElement("span");
        chip.className = "db-chip";
        const strong = document.createElement("strong");
        strong.textContent = String(cnt);
        chip.append(document.createTextNode(tbl + ": "), strong);
        wrap.appendChild(chip);
      }
    } catch (err) {
      if (err.status !== 401) el("db-url").textContent = err.message;
    }
  }

  async function queryDbTable() {
    const table = el("db-table-select").value;
    try {
      const rows = await apiFetch(`/api/db/table/${encodeURIComponent(table)}`);
      const thead = el("db-preview-head");
      const tbody = el("db-preview-body");
      thead.replaceChildren();
      tbody.replaceChildren();
      if (!rows || rows.length === 0) {
        const tr = document.createElement("tr");
        const td = document.createElement("td");
        td.className = "muted-empty";
        td.textContent = `Table '${table}' is currently empty.`;
        tr.appendChild(td);
        tbody.appendChild(tr);
        return;
      }
      const cols = Object.keys(rows[0]);
      const htr = document.createElement("tr");
      cols.forEach((c) => {
        const th = document.createElement("th");
        th.textContent = c;
        htr.appendChild(th);
      });
      thead.appendChild(htr);
      rows.forEach((row) => {
        const tr = document.createElement("tr");
        cols.forEach((c) => {
          const td = document.createElement("td");
          td.className = "mono";
          const val = row[c];
          td.textContent = val == null ? "—" : String(val);
          tr.appendChild(td);
        });
        tbody.appendChild(tr);
      });
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    }
  }

  async function testAuditTrigger() {
    const box = el("db-trigger-result");
    try {
      const res = await apiFetch("/api/db/verify-immutability", { method: "POST" });
      box.textContent = (res.immutable ? "✓ Trigger blocked UPDATE: " : "⚠ ") + res.message;
      box.className = "modal-note " + (res.immutable ? "result-ok" : "result-err");
    } catch (err) {
      box.textContent = err.message;
      box.className = "modal-note result-err";
    }
  }

  async function testExternalDb(e) {
    e.preventDefault();
    const box = el("db-test-result");
    const btn = el("btn-db-test");
    btn.disabled = true;
    try {
      const res = await apiFetch("/api/db/test-connection", {
        method: "POST",
        body: JSON.stringify({
          url: el("db-ext-url").value.trim(),
          username: el("db-ext-user").value.trim(),
          password: el("db-ext-pass").value,
        }),
      });
      if (res.connected) {
        box.textContent = `✓ Connected (${res.engine}) · ${res.tableCount} tables: ${(res.tables || []).slice(0, 8).join(", ")}`;
        box.className = "modal-note result-ok";
      } else {
        box.textContent = `✕ Failed: ${res.error}`;
        box.className = "modal-note result-err";
      }
      el("db-ext-pass").value = "";
    } catch (err) {
      box.textContent = err.message;
      box.className = "modal-note result-err";
    } finally {
      btn.disabled = false;
    }
  }

  async function replayIbmCluster() {
    const btn = el("btn-replay-ibm");
    btn.disabled = true;
    const batch = Date.now();
    try {
      showToast("Streaming real IBM HI-Small cluster (7 ACH transfers)…", "ok");
      for (let i = 0; i < IBM_CLUSTER.length; i++) {
        await apiFetch("/api/transfers", {
          method: "POST",
          headers: { "Idempotency-Key": `ibm-ui-${batch}-${i + 1}` },
          body: JSON.stringify(IBM_CLUSTER[i]),
        });
        await pollOnce();
        if (i + 1 < IBM_CLUSTER.length) await new Promise((r) => setTimeout(r, 700));
      }
      await refreshDbOverview();
      await queryDbTable();
      showToast("IBM HI-Small cluster streamed live!", "ok");
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    } finally {
      btn.disabled = false;
    }
  }

  async function handleStart() {
    try {
      await apiFetch("/api/simulator/start", { method: "POST" });
      showToast("Normal traffic started.", "ok");
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
    }
  }

  async function handleScam() {
    try {
      await apiFetch("/api/simulator/scam", { method: "POST" });
      showToast("Scam scenario triggered — watching the trail…", "ok");
      setTimeout(pollOnce, 350);
    } catch (err) {
      if (err.status === 409) showToast("Scam already ran since last reset — press Reset first.", "error");
      else if (err.status !== 401) showToast(err.message, "error");
    }
  }

  async function handleReset() {
    try {
      await apiFetch("/api/simulator/reset", { method: "POST" });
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
      showToast("Demo data reset (immutable audit log preserved).", "ok");
      await pollOnce();
    } catch (err) {
      if (err.status !== 401) showToast(err.message, "error");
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
      if (err.status !== 401) showToast(err.message || "Report endpoint unavailable yet.", "error");
    } finally {
      btn.disabled = false;
    }
  }

  function wireControls() {
    el("login-form").addEventListener("submit", handleLogin);
    el("register-form").addEventListener("submit", handleRegister);
    el("auth-tab-signin").addEventListener("click", () => setAuthTab("signin"));
    el("auth-tab-register").addEventListener("click", () => setAuthTab("register"));
    el("btn-logout").addEventListener("click", handleLogout);
    document.querySelectorAll("[data-user]").forEach((btn) => {
      btn.addEventListener("click", () => fillDemoRole(btn.dataset.user));
    });
    el("login-pass").addEventListener("input", () => {
      el("login-pass-hint").textContent = "";
    });

    el("btn-start").addEventListener("click", handleStart);
    el("btn-scam").addEventListener("click", handleScam);
    el("btn-reset").addEventListener("click", handleReset);
    el("btn-report").addEventListener("click", handleReport);
    el("btn-approve-hold").addEventListener("click", approveHold);
    el("allowlist-form").addEventListener("submit", addAllowlist);
    el("btn-import-sample").addEventListener("click", () => {
      el("import-input").value = "Victim sends ₹50,000 to C. C sends 8k each to M1, M2, M3, M4. M1 withdraws 8000. C sends 8000 to M5.";
    });
    el("import-file").addEventListener("change", (e) => {
      const file = e.target.files && e.target.files[0];
      if (!file) return;
      const reader = new FileReader();
      reader.onload = () => { el("import-input").value = String(reader.result || ""); };
      reader.readAsText(file);
    });
    el("btn-import-parse").addEventListener("click", parseImportText);
    el("btn-import-download").addEventListener("click", downloadParsedCsv);
    el("btn-import-stream").addEventListener("click", streamParsedTransfers);

    document.querySelectorAll("[data-mode]").forEach((btn) => {
      btn.addEventListener("click", () => setRolloutMode(btn.dataset.mode));
    });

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
        if (state.consoleTab === "db") {
          refreshDbOverview();
          queryDbTable();
        }
      });
    });

    el("btn-db-refresh").addEventListener("click", refreshDbOverview);
    el("btn-db-immutability").addEventListener("click", testAuditTrigger);
    el("db-test-form").addEventListener("submit", testExternalDb);
    el("btn-db-load-table").addEventListener("click", queryDbTable);
    el("db-table-select").addEventListener("change", queryDbTable);
    el("btn-replay-ibm").addEventListener("click", replayIbmCluster);

    el("release-cancel").addEventListener("click", closeReleaseModal);
    el("release-modal-close").addEventListener("click", closeReleaseModal);
    el("release-confirm").addEventListener("click", confirmRelease);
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
    syncRolloutUI();
    openLoginModal();
    setInterval(pollOnce, POLL_MS);
  });
})();
