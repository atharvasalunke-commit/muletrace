/* MuleTrace Dashboard — polls backend every 2s per docs/design.md & contracts/README.md */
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
    polling: false,
    cy: null,
    toastTimer: null,
    layoutSig: "",
  };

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
            "color": "#e8eefc",
            "font-size": 10.5,
            "font-weight": 600,
            "text-wrap": "wrap",
            "text-max-width": 88,
            "text-valign": "center",
            "text-halign": "center",
            "background-color": "#334155",
            "border-width": 2,
            "border-color": "#64748b",
            "width": 60,
            "height": 60,
          },
        },
        {
          selector: 'node[role="VICTIM"]',
          style: {
            "background-color": "#1d4ed8",
            "border-color": "#60a5fa",
            "width": 68,
            "height": 68,
          },
        },
        {
          selector: 'node[role="SUSPECT"]',
          style: {
            "background-color": "#b91c1c",
            "border-color": "#fca5a5",
            "border-width": 3.5,
            "width": 86,
            "height": 86,
          },
        },
        {
          selector: 'node[role="MULE_HELD"]',
          style: {
            "background-color": "#b45309",
            "border-color": "#fcd34d",
            "border-width": 3,
            "width": 80,
            "height": 80,
          },
        },
        {
          selector: 'node[role="MULE_CLEAR"]',
          style: {
            "background-color": "#334155",
            "border-color": "#94a3b8",
            "border-style": "dashed",
            "width": 64,
            "height": 64,
          },
        },
        {
          selector: 'node[role="CASH_OUT"]',
          style: {
            "shape": "diamond",
            "background-color": "#6b21a8",
            "border-color": "#d8b4fe",
            "width": 68,
            "height": 68,
          },
        },
        {
          selector: "edge",
          style: {
            "curve-style": "bezier",
            "target-arrow-shape": "triangle",
            "arrow-scale": 1.1,
            "width": 2,
            "line-color": "#475569",
            "target-arrow-color": "#475569",
            "label": "data(label)",
            "font-size": 10,
            "color": "#cbd5e1",
            "text-background-color": "#0b1122",
            "text-background-opacity": 0.85,
            "text-background-padding": 2,
            "text-rotation": "autorotate",
          },
        },
        {
          selector: 'edge[kind="CASE"]',
          style: {
            "width": 3.2,
            "line-color": "#f59e0b",
            "target-arrow-color": "#f59e0b",
            "color": "#fde68a",
          },
        },
        {
          selector: 'edge[kind="WITHDRAWAL"]',
          style: {
            "width": 2.6,
            "line-color": "#c084fc",
            "target-arrow-color": "#c084fc",
            "color": "#e9d5ff",
          },
        },
        {
          selector: 'edge[kind="BLOCKED"]',
          style: {
            "width": 3,
            "line-style": "dashed",
            "line-color": "#ef4444",
            "target-arrow-color": "#ef4444",
            "color": "#fca5a5",
          },
        },
      ],
    });
  }

  function buildNodeRole(accInfo) {
    if (!accInfo) return "NORMAL";
    if (accInfo.role === "VICTIM") return "VICTIM";
    if (accInfo.role === "SUSPECT") return "SUSPECT";
    if (accInfo.role === "MULE") {
      return Number(accInfo.heldAmount) > 0 ? "MULE_HELD" : "MULE_CLEAR";
    }
    return "NORMAL";
  }

  function renderGraph() {
    if (!state.cy) return;

    const caseDetail = state.selectedCase;
    const caseAccMap = new Map();
    const caseTxIds = new Set();
    if (caseDetail) {
      for (const acc of caseDetail.accounts || []) {
        caseAccMap.set(String(acc.id), acc);
      }
      for (const tr of caseDetail.transfers || []) {
        caseTxIds.add(tr.id);
      }
    }

    const useCaseOnly = state.viewMode === "case" && caseDetail;
    const nodesMap = new Map();
    const edgesList = [];

    const addNode = (id, rawName) => {
      const key = String(id);
      if (nodesMap.has(key)) return;
      if (key === CASH_NODE_ID) {
        nodesMap.set(key, { data: { id: key, label: "CASH\nOUT", role: "CASH_OUT" } });
        return;
      }
      const info = caseAccMap.get(key);
      const displayName = (info && info.name) || rawName || `#${key}`;
      const role = buildNodeRole(info);
      let label = displayName;
      if (info && info.role === "SUSPECT" && info.status === "FROZEN") {
        label += `\nFROZEN\n${formatINR(info.heldAmount)}`;
      } else if (info && Number(info.heldAmount) > 0) {
        label += `\nHeld ${formatINR(info.heldAmount)}`;
      }
      nodesMap.set(key, { data: { id: key, label, role } });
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
        const kind = tr.status === "BLOCKED" ? "BLOCKED" : tr.type === "WITHDRAWAL" ? "WITHDRAWAL" : "CASE";
        const lbl = tr.status === "BLOCKED" ? `BLOCKED ${formatINR(tr.amount)}` : formatINR(tr.amount);
        edgesList.push({ data: { id: `tx-${tr.id}`, source: fromId, target: toId, label: lbl, kind } });
      }
    } else {
      for (const tx of state.transactions) {
        const fromId = String(tx.from);
        const toId = tx.type === "WITHDRAWAL" || tx.to == null ? CASH_NODE_ID : String(tx.to);
        addNode(fromId, tx.fromName);
        addNode(toId, tx.toName);
        const isCaseEdge = caseTxIds.has(tx.id);
        let kind = "NORMAL";
        if (tx.status === "BLOCKED") kind = "BLOCKED";
        else if (tx.type === "WITHDRAWAL") kind = "WITHDRAWAL";
        else if (isCaseEdge) kind = "CASE";
        const lbl = tx.status === "BLOCKED" ? `BLOCKED ${formatINR(tx.amount)}` : formatINR(tx.amount);
        edgesList.push({ data: { id: `tx-${tx.id}`, source: fromId, target: toId, label: lbl, kind } });
      }
    }

    const totalElements = nodesMap.size + edgesList.length;
    el("graph-empty").classList.toggle("hidden", totalElements > 0);
    el("graph-sub").textContent = useCaseOnly
      ? `Case #${caseDetail.id} trail — ${nodesMap.size} nodes, ${edgesList.length} transfers`
      : `${nodesMap.size} accounts, ${edgesList.length} transfers live`;

    const positions = new Map();
    if (useCaseOnly) {
      const victims = [];
      const suspects = [];
      const mules = [];
      for (const node of nodesMap.values()) {
        const r = node.data.role;
        if (r === "VICTIM") victims.push(node.data.id);
        else if (r === "SUSPECT") suspects.push(node.data.id);
        else if (r === "MULE_HELD" || r === "MULE_CLEAR") mules.push(node.data.id);
      }
      const rowLayout = (ids, y, stepX) => {
        const startX = -((ids.length - 1) * stepX) / 2;
        ids.forEach((id, i) => positions.set(id, { x: startX + i * stepX, y }));
      };
      rowLayout(victims, 0, 150);
      rowLayout(suspects, 145, 160);
      rowLayout(mules, 300, 145);
      if (nodesMap.has(CASH_NODE_ID)) {
        const wdEdge = edgesList.find((e) => e.data.target === CASH_NODE_ID);
        const anchor = wdEdge && positions.get(wdEdge.data.source);
        positions.set(CASH_NODE_ID, { x: anchor ? anchor.x : 0, y: 445 });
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
        state.cy.fit(undefined, 42);
      } else {
        state.cy.layout({
          name: "cose",
          padding: 40,
          nodeRepulsion: () => 9000,
          idealEdgeLength: () => 115,
          animate: false,
        }).run();
        state.cy.fit(undefined, 36);
      }
    }
  }

  function renderKpis() {
    el("kpi-cases").textContent = String(state.cases.length);
    const c = state.selectedCase;
    if (!c) {
      el("kpi-source").textContent = "₹0";
      el("kpi-source-sub").textContent = "No active case";
      el("kpi-held").textContent = "₹0";
      el("kpi-withdrawn").textContent = "₹0";
      el("kpi-check-sub").textContent = "Check: source = held + withdrawn";
      el("kpi-risk-sub").textContent = "Alert threshold: 0.80";
      return;
    }
    el("kpi-source").textContent = formatINR(c.sourceAmount);
    el("kpi-source-sub").textContent = `Case #${c.id} (${c.status})`;
    el("kpi-held").textContent = formatINR(c.heldAmount);
    el("kpi-withdrawn").textContent = formatINR(c.withdrawnAmount);
    const sum = Number(c.heldAmount) + Number(c.withdrawnAmount);
    const ok = Math.abs(sum - Number(c.sourceAmount)) < 0.01;
    el("kpi-check-sub").textContent = ok
      ? `Verified: ${formatINR(c.heldAmount)} + ${formatINR(c.withdrawnAmount)} = ${formatINR(c.sourceAmount)}`
      : `Mismatch: ${formatINR(sum)} vs ${formatINR(c.sourceAmount)}`;
    el("kpi-risk-sub").textContent = `Selected case score: ${Number(c.riskScore).toFixed(2)}`;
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

    el("case-conservation").textContent =
      `source ${formatINR(c.sourceAmount)} = held ${formatINR(c.heldAmount)} + lost ${formatINR(c.withdrawnAmount)}`;
    el("case-risk-val").textContent = Number(c.riskScore).toFixed(2);

    const reasonsList = el("case-reasons");
    reasonsList.replaceChildren();
    const reasons = c.reasons && c.reasons.length ? c.reasons : ["No reasons returned by model."];
    for (const r of reasons) {
      const li = document.createElement("li");
      li.textContent = r;
      reasonsList.appendChild(li);
    }

    const tbody = el("case-accounts-body");
    tbody.replaceChildren();
    for (const acc of c.accounts || []) {
      const tr = document.createElement("tr");

      const tdName = document.createElement("td");
      tdName.textContent = acc.name || `#${acc.id}`;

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
      tdHeld.className = "num mono";
      tdHeld.textContent = formatINR(acc.heldAmount);

      const tdAct = document.createElement("td");
      if (acc.role !== "VICTIM" && (Number(acc.heldAmount) > 0 || acc.status === "FROZEN")) {
        const relBtn = document.createElement("button");
        relBtn.type = "button";
        relBtn.className = "btn btn-release";
        relBtn.textContent = "Release";
        relBtn.addEventListener("click", () => handleRelease(c.id, acc.id, acc.name));
        tdAct.appendChild(relBtn);
      }

      tr.append(tdName, tdRole, tdStatus, tdHeld, tdAct);
      tbody.appendChild(tr);
    }
  }

  function renderFeed() {
    el("feed-sub").textContent = `${state.transactions.length} transactions loaded`;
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

    const recent = state.transactions.slice(-MAX_FEED_ROWS).reverse();
    for (const tx of recent) {
      const tr = document.createElement("tr");

      const tdId = document.createElement("td");
      tdId.className = "mono";
      tdId.textContent = `#${tx.id}`;

      const tdTime = document.createElement("td");
      tdTime.className = "mono";
      tdTime.textContent = formatTime(tx.createdAt);

      const tdFrom = document.createElement("td");
      tdFrom.textContent = tx.fromName || `#${tx.from}`;

      const tdTo = document.createElement("td");
      tdTo.textContent = tx.type === "WITHDRAWAL" || tx.to == null ? "CASH OUT" : (tx.toName || `#${tx.to}`);

      const tdType = document.createElement("td");
      tdType.textContent = tx.type;

      const tdAmt = document.createElement("td");
      tdAmt.className = "num mono";
      tdAmt.textContent = formatINR(tx.amount);

      const tdStatus = document.createElement("td");
      const stBadge = document.createElement("span");
      stBadge.className = "badge " + (tx.status === "BLOCKED" ? "badge-blocked" : "badge-completed");
      stBadge.textContent = tx.status;
      tdStatus.appendChild(stBadge);

      const tdScore = document.createElement("td");
      tdScore.className = "num mono";
      tdScore.textContent = tx.riskScore == null ? "—" : Number(tx.riskScore).toFixed(2);

      tr.append(tdId, tdTime, tdFrom, tdTo, tdType, tdAmt, tdStatus, tdScore);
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

  async function pollOnce() {
    if (state.polling) return;
    state.polling = true;
    try {
      const [newTxs, cases] = await Promise.all([
        apiFetch(`/api/transactions?afterId=${state.afterId}`),
        apiFetch("/api/cases"),
      ]);

      if (Array.isArray(newTxs) && newTxs.length > 0) {
        for (const tx of newTxs) {
          if (!state.txById.has(tx.id)) {
            state.txById.add(tx.id);
            state.transactions.push(tx);
          }
          if (tx.id > state.afterId) state.afterId = tx.id;
        }
      }

      if (Array.isArray(cases)) {
        state.cases = cases;
        if (state.cases.length === 0) {
          state.selectedCaseId = null;
          state.selectedCase = null;
        } else if (state.selectedCaseId == null || !state.cases.some((c) => c.id === state.selectedCaseId)) {
          state.selectedCaseId = state.cases[0].id;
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
    } catch (err) {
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
      if (err.status === 409) {
        showToast("Scam already ran since last reset — press Reset first.", "error");
      } else {
        showToast(err.message, "error");
      }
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
      state.layoutSig = "";
      el("case-report-text").classList.add("hidden");
      el("case-report-text").textContent = "";
      renderCasesList();
      renderCaseDetail();
      renderKpis();
      renderFeed();
      renderGraph();
      showToast("Demo data reset.", "ok");
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  async function handleRelease(caseId, accountId, name) {
    try {
      const updated = await apiFetch(`/api/cases/${caseId}/release`, {
        method: "POST",
        body: JSON.stringify({ accountId }),
      });
      state.selectedCase = updated;
      renderCaseDetail();
      renderKpis();
      renderGraph();
      showToast(`Released hold on ${name || `#${accountId}`}.`, "ok");
    } catch (err) {
      showToast(err.message || "Release endpoint unavailable.", "error");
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
      el("btn-view-all").classList.add("active");
      el("btn-view-case").classList.remove("active");
      renderGraph();
    });
    el("btn-view-case").addEventListener("click", () => {
      state.viewMode = "case";
      el("btn-view-case").classList.add("active");
      el("btn-view-all").classList.remove("active");
      renderGraph();
    });
    el("btn-fit").addEventListener("click", () => {
      if (state.cy) state.cy.fit(undefined, 34);
    });
  }

  document.addEventListener("DOMContentLoaded", () => {
    initGraph();
    wireControls();
    pollOnce();
    setInterval(pollOnce, POLL_MS);
  });
})();
