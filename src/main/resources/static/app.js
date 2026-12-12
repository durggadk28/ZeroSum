(() => {
    "use strict";

    const state = {
        groupId: 1,
        dashboard: null,
        splitMode: "equal",
        demoMode: window.localStorage.getItem("zerosum-demo-mode") !== "false"
    };

    const inrFormatter = new Intl.NumberFormat("en-IN", {
        style: "currency",
        currency: "INR",
        minimumFractionDigits: 2,
        maximumFractionDigits: 2
    });

    const el = (id) => document.getElementById(id);

    function escapeHtml(value) {
        if (value === null || value === undefined) {
            return "";
        }
        return String(value)
            .replaceAll("&", "&amp;")
            .replaceAll("<", "&lt;")
            .replaceAll(">", "&gt;")
            .replaceAll('"', "&quot;")
            .replaceAll("'", "&#39;");
    }

    function formatInr(amount) {
        const numeric = Number(amount ?? 0);
        return inrFormatter.format(Number.isFinite(numeric) ? numeric : 0);
    }

    function formatSignedInr(amount) {
        const numeric = Number(amount ?? 0);
        if (!Number.isFinite(numeric) || Math.abs(numeric) < 0.005) {
            return formatInr(0);
        }
        return (numeric > 0 ? "+" : "-") + formatInr(Math.abs(numeric));
    }

    function formatTime(isoString) {
        if (!isoString) {
            return "—";
        }
        const date = new Date(isoString);
        if (Number.isNaN(date.getTime())) {
            return String(isoString);
        }
        return date.toLocaleString("en-IN", {
            dateStyle: "medium",
            timeStyle: "short"
        });
    }

    function showToast(message, type = "info") {
        const container = el("toast-container");
        const toast = document.createElement("div");
        toast.className = `toast ${type === "error" ? "toast-error" : type === "success" ? "toast-success" : ""}`;
        toast.textContent = message;
        container.appendChild(toast);
        window.setTimeout(() => {
            toast.remove();
        }, 4500);
    }

    async function apiRequest(url, options = {}) {
        const response = await fetch(url, {
            headers: {
                "Content-Type": "application/json",
                ...(options.headers || {})
            },
            ...options
        });

        const text = await response.text();
        let data = null;
        if (text) {
            try {
                data = JSON.parse(text);
            } catch {
                data = null;
            }
        }

        if (!response.ok) {
            if (response.status === 404 || response.status === 405) {
                const detail = data?.error || `${options.method || "GET"} ${url} returned ${response.status}.`;
                throw new Error(detail);
            }
            throw new Error(data?.error || `Request failed with status ${response.status}`);
        }
        return data;
    }

    async function loadDashboard(groupId) {
        state.groupId = groupId;
        el("group-id-input").value = String(groupId);
        try {
            const data = await apiRequest(`/api/groups/${encodeURIComponent(groupId)}/dashboard`);
            state.dashboard = data;
            renderDashboard(data);
        } catch (err) {
            showToast(err.message, "error");
        }
    }

    function renderDashboard(data) {
        el("group-name").textContent = `${data.groupName} (#${data.groupId})`;
        el("kpi-total-spend").textContent = formatInr(data.totalSpend);

        const rawCount = (data.rawDebts || []).length;
        const simplifiedCount = (data.simplifiedTransfers || []).length;
        el("kpi-raw-edges").textContent = String(rawCount);
        el("kpi-simplified-edges").textContent = String(simplifiedCount);

        const netSum = (data.members || []).reduce((acc, m) => acc + Number(m.netBalance || 0), 0);
        el("kpi-zero-sum").textContent = formatInr(Math.abs(netSum) < 0.005 ? 0 : netSum);

        renderMembers(data.members || []);
        renderCategories(data.categoryTotals || []);
        renderDebtComparison(data.rawDebts || [], data.simplifiedTransfers || []);
        renderExpenses(data.expenses || []);
        renderSettlements(data.settlements || []);
        renderAuditLogs(data.auditLogs || []);
    }

    function renderMembers(members) {
        const container = el("members-list");
        if (members.length === 0) {
            container.innerHTML = `<div class="empty-state">No members in this group.</div>`;
            return;
        }
        container.innerHTML = members.map((m) => {
            const bal = Number(m.netBalance || 0);
            const cls = Math.abs(bal) < 0.005 ? "balance-zero" : bal > 0 ? "balance-pos" : "balance-neg";
            const statusHint = Math.abs(bal) < 0.005 ? "Settled" : bal > 0 ? "Receives" : "Owes";
            return `
                <div class="member-row">
                    <div class="member-meta">
                        <div class="member-name">
                            <span>${escapeHtml(m.name)}</span>
                            <span class="role-chip">${escapeHtml(m.role)}</span>
                        </div>
                        <span class="member-sub">${escapeHtml(m.upiId)} · ${statusHint}</span>
                    </div>
                    <span class="balance-pill mono ${cls}">${formatSignedInr(bal)}</span>
                </div>
            `;
        }).join("");
    }

    function renderCategories(categories) {
        const container = el("category-bars");
        el("category-count-badge").textContent = `${categories.length} ${categories.length === 1 ? "category" : "categories"}`;
        if (categories.length === 0) {
            container.innerHTML = `<div class="empty-state">No category spend recorded yet.</div>`;
            return;
        }
        container.innerHTML = categories.map((c) => {
            const pct = Math.max(0, Math.min(100, Number(c.percentage || 0)));
            return `
                <div class="cat-row">
                    <div class="cat-labels">
                        <span>${escapeHtml(c.category)}</span>
                        <span class="mono">${formatInr(c.totalAmount)} (${pct.toFixed(1)}%)</span>
                    </div>
                    <div class="cat-track">
                        <div class="cat-fill" style="width: ${pct}%"></div>
                    </div>
                </div>
            `;
        }).join("");
    }

    function renderEdgeCard(edge, allowQuickSettle, index = 0) {
        const upiInfo = edge.toUpiId ? `UPI: ${escapeHtml(edge.toUpiId)}` : "";
        const settleBtn = allowQuickSettle
            ? `<button type="button" class="btn btn-accent" data-settle-edge="${index}">Settle</button>`
            : "";
        return `
            <div class="edge-card">
                <div class="edge-flow">
                    <div>
                        <strong>${escapeHtml(edge.fromUserName)}</strong>
                        <span class="edge-arrow">→</span>
                        <strong>${escapeHtml(edge.toUserName)}</strong>
                    </div>
                    <span class="member-sub">${upiInfo}</span>
                </div>
                <div class="edge-actions">
                    <span class="mono">${formatInr(edge.amount)}</span>
                    ${settleBtn}
                </div>
            </div>
        `;
    }

    function renderDebtComparison(rawDebts, simplified) {
        el("raw-count-pill").textContent = `${rawDebts.length} ${rawDebts.length === 1 ? "edge" : "edges"}`;
        el("simplified-count-pill").textContent = `${simplified.length} ${simplified.length === 1 ? "transfer" : "transfers"}`;

        let savingsText = "All settled";
        if (rawDebts.length > 0) {
            const difference = rawDebts.length - simplified.length;
            if (difference >= 0) {
                const reduction = Math.round((difference / rawDebts.length) * 100);
                savingsText = `${reduction}% fewer transfers (${rawDebts.length} → ${simplified.length})`;
            } else {
                savingsText = `${Math.abs(difference)} more transfers (${rawDebts.length} → ${simplified.length})`;
            }
        }
        el("savings-badge").textContent = savingsText;

        const rawContainer = el("raw-debts-list");
        rawContainer.innerHTML = rawDebts.length === 0
            ? `<div class="empty-state">No outstanding pairwise debts.</div>`
            : rawDebts.map((edge, idx) => renderEdgeCard(edge, false, idx)).join("");

        const simContainer = el("simplified-debts-list");
        simContainer.innerHTML = simplified.length === 0
            ? `<div class="empty-state">Group is settled to zero.</div>`
            : simplified.map((edge, idx) => renderEdgeCard(edge, true, idx)).join("");

        simContainer.querySelectorAll("[data-settle-edge]").forEach((btn) => {
            btn.addEventListener("click", () => {
                const index = Number(btn.getAttribute("data-settle-edge"));
                const edge = simplified[index];
                if (edge) {
                    openSettlementModal(edge);
                }
            });
        });
    }

    function renderExpenses(expenses) {
        el("expense-count-badge").textContent = `${expenses.length} ${expenses.length === 1 ? "expense" : "expenses"}`;
        const container = el("expenses-list");
        if (expenses.length === 0) {
            container.innerHTML = `<div class="empty-state">No expenses recorded in this group.</div>`;
            return;
        }
        container.innerHTML = expenses.map((exp) => {
            const splitsHtml = (exp.splits || []).map((s) =>
                `<span class="split-chip">${escapeHtml(s.userName)}: <span class="mono">${formatInr(s.shareAmount)}</span></span>`
            ).join("");
            return `
                <div class="item-card">
                    <div class="item-top">
                        <div>
                            <div class="item-title">${escapeHtml(exp.title)}</div>
                            <div class="item-sub">
                                ${escapeHtml(exp.category)} · Paid by <strong>${escapeHtml(exp.paidByName)}</strong> · ${formatTime(exp.createdAt)}
                            </div>
                        </div>
                        <span class="item-amount mono">${formatInr(exp.totalAmount)}</span>
                    </div>
                    <div class="split-chips">${splitsHtml}</div>
                    <div class="item-actions">
                        <button type="button" class="btn btn-ghost" data-edit-expense="${exp.id}">Edit</button>
                        <button type="button" class="btn btn-danger-ghost" data-delete-expense="${exp.id}">Delete</button>
                    </div>
                </div>
            `;
        }).join("");

        container.querySelectorAll("[data-edit-expense]").forEach((btn) => {
            btn.addEventListener("click", () => {
                const id = Number(btn.getAttribute("data-edit-expense"));
                const expense = expenses.find((e) => e.id === id);
                if (expense) {
                    openExpenseModal(expense);
                }
            });
        });

        container.querySelectorAll("[data-delete-expense]").forEach((btn) => {
            btn.addEventListener("click", async () => {
                const id = Number(btn.getAttribute("data-delete-expense"));
                if (!window.confirm(`Delete expense #${id}? This will cascade-delete its ledger entries.`)) {
                    return;
                }
                try {
                    await apiRequest(`/api/expenses/${id}`, { method: "DELETE" });
                    showToast(`Deleted expense #${id}.`, "success");
                    await loadDashboard(state.groupId);
                } catch (err) {
                    showToast(err.message, "error");
                }
            });
        });
    }

    function renderSettlements(settlements) {
        el("settlement-count-badge").textContent = `${settlements.length} ${settlements.length === 1 ? "settlement" : "settlements"}`;
        const container = el("settlements-list");
        if (settlements.length === 0) {
            container.innerHTML = `<div class="empty-state">No settlements initiated yet.</div>`;
            return;
        }
        container.innerHTML = settlements.map((s) => {
            const utrText = s.utrNumber ? `UTR: ${escapeHtml(s.utrNumber)}` : "No UTR yet";
            const confirmBtn = s.status === "PENDING" && state.demoMode
                ? `<button type="button" class="btn btn-accent" data-confirm-settlement="${s.id}">Confirm (Demo)</button>`
                : "";
            return `
                <div class="item-card">
                    <div class="item-top">
                        <div>
                            <div class="item-title">
                                ${escapeHtml(s.payerName)} → ${escapeHtml(s.payeeName)}
                                <span class="status-pill status-${escapeHtml(s.status)}">${escapeHtml(s.status)}</span>
                            </div>
                            <div class="item-sub">${utrText} · ${formatTime(s.createdAt)}</div>
                        </div>
                        <span class="item-amount mono">${formatInr(s.amount)}</span>
                    </div>
                    ${confirmBtn ? `<div class="item-actions">${confirmBtn}</div>` : ""}
                </div>
            `;
        }).join("");

        container.querySelectorAll("[data-confirm-settlement]").forEach((btn) => {
            btn.addEventListener("click", () => {
                const id = Number(btn.getAttribute("data-confirm-settlement"));
                const settlement = settlements.find((s) => s.id === id);
                if (settlement) {
                    openConfirmSettlementModal(settlement);
                }
            });
        });
    }

    function renderAuditLogs(logs) {
        el("audit-count-badge").textContent = `${logs.length} ${logs.length === 1 ? "entry" : "entries"}`;
        const body = el("audit-log-body");
        if (logs.length === 0) {
            body.innerHTML = `<tr><td colspan="5"><div class="empty-state">No audit trigger events recorded yet.</div></td></tr>`;
            return;
        }
        body.innerHTML = logs.map((entry) => `
            <tr>
                <td>${formatTime(entry.changedAt)}</td>
                <td><span class="pill">${escapeHtml(entry.actionType)}</span></td>
                <td class="mono">${escapeHtml(entry.tableName)} #${entry.recordId}</td>
                <td class="json-snippet">${escapeHtml(entry.oldValue || "—")}</td>
                <td class="json-snippet">${escapeHtml(entry.newValue || "—")}</td>
            </tr>
        `).join("");
    }

    function openExpenseModal(expenseToEdit = null) {
        const members = state.dashboard?.members || [];
        if (members.length === 0 && !expenseToEdit) {
            showToast("Load a group with members before adding an expense.", "error");
            return;
        }

        const isEdit = Boolean(expenseToEdit);
        el("expense-modal-title").textContent = isEdit ? `Edit Expense #${expenseToEdit.id}` : "Add Expense";
        el("expense-edit-id").value = isEdit ? String(expenseToEdit.id) : "";
        el("expense-title-input").value = isEdit ? expenseToEdit.title : "";
        el("expense-category-input").value = isEdit ? expenseToEdit.category : "";
        el("expense-create-only-fields").classList.toggle("hidden", isEdit);
        el("expense-paid-by-select").required = !isEdit;
        el("expense-amount-input").required = !isEdit;

        if (!isEdit) {
            el("expense-amount-input").value = "";
            el("expense-paid-by-select").innerHTML = members.map((m) =>
                `<option value="${m.userId}">${escapeHtml(m.name)}</option>`
            ).join("");
            setSplitMode("equal");
            renderSplitChecklist(members);
        }

        el("expense-modal").showModal();
    }

    function renderSplitChecklist(members) {
        const container = el("split-participants-list");
        container.innerHTML = members.map((m) => `
            <div class="split-participant-row">
                <label>
                    <input type="checkbox" class="split-member-checkbox" value="${m.userId}" checked>
                    <span>${escapeHtml(m.name)}</span>
                </label>
                <input type="number" step="0.01" min="0.01" placeholder="Share ₹"
                       class="split-custom-input ${state.splitMode === "custom" ? "" : "hidden"}"
                       data-custom-user="${m.userId}">
            </div>
        `).join("");
        updateCustomSplitHint();
    }

    function setSplitMode(mode) {
        state.splitMode = mode;
        document.querySelectorAll("[data-split-mode]").forEach((btn) => {
            btn.classList.toggle("active", btn.getAttribute("data-split-mode") === mode);
        });
        document.querySelectorAll(".split-custom-input").forEach((input) => {
            input.classList.toggle("hidden", mode !== "custom");
        });
        el("custom-split-hint").classList.toggle("hidden", mode !== "custom");
        updateCustomSplitHint();
    }

    function updateCustomSplitHint() {
        if (state.splitMode !== "custom") {
            return;
        }
        const total = Number(el("expense-amount-input").value || 0);
        let allocated = 0;
        document.querySelectorAll(".split-participant-row").forEach((row) => {
            const checked = row.querySelector(".split-member-checkbox").checked;
            const amount = Number(row.querySelector(".split-custom-input").value || 0);
            if (checked && Number.isFinite(amount)) {
                allocated += amount;
            }
        });
        const diff = total - allocated;
        el("custom-split-hint").textContent =
            `Allocated ${formatInr(allocated)} of ${formatInr(total)} (remaining: ${formatInr(diff)})`;
    }

    async function submitExpenseForm(event) {
        event.preventDefault();
        const editId = el("expense-edit-id").value;
        const title = el("expense-title-input").value.trim();
        const category = el("expense-category-input").value.trim();

        try {
            if (editId) {
                await apiRequest(`/api/expenses/${encodeURIComponent(editId)}`, {
                    method: "PUT",
                    body: JSON.stringify({ title, category })
                });
                showToast(`Updated expense #${editId}.`, "success");
            } else {
                const paidBy = Number(el("expense-paid-by-select").value);
                const totalAmount = Number(el("expense-amount-input").value);
                const payload = {
                    paidBy,
                    title,
                    category,
                    totalAmount
                };

                const rows = Array.from(document.querySelectorAll(".split-participant-row"));
                if (state.splitMode === "custom") {
                    const customSplits = {};
                    rows.forEach((row) => {
                        const checked = row.querySelector(".split-member-checkbox").checked;
                        const input = row.querySelector(".split-custom-input");
                        const userId = input.getAttribute("data-custom-user");
                        const value = Number(input.value);
                        if (checked && value > 0) {
                            customSplits[userId] = value;
                        }
                    });
                    payload.customSplits = customSplits;
                } else {
                    payload.participantIds = rows
                        .map((row) => row.querySelector(".split-member-checkbox"))
                        .filter((cb) => cb.checked)
                        .map((cb) => Number(cb.value));
                }

                await apiRequest(`/api/groups/${encodeURIComponent(state.groupId)}/expenses`, {
                    method: "POST",
                    body: JSON.stringify(payload)
                });
                showToast("Expense added to ledger.", "success");
            }

            el("expense-modal").close();
            await loadDashboard(state.groupId);
        } catch (err) {
            showToast(err.message, "error");
        }
    }

    function openSettlementModal(prefillEdge = null) {
        const members = state.dashboard?.members || [];
        if (members.length < 2) {
            showToast("At least two group members are required to settle a debt.", "error");
            return;
        }

        const optionsHtml = members.map((m) =>
            `<option value="${m.userId}">${escapeHtml(m.name)}</option>`
        ).join("");
        el("settlement-payer-select").innerHTML = optionsHtml;
        el("settlement-payee-select").innerHTML = optionsHtml;
        el("settlement-utr-input").value = "";

        if (prefillEdge) {
            el("settlement-payer-select").value = String(prefillEdge.fromUserId);
            el("settlement-payee-select").value = String(prefillEdge.toUserId);
            el("settlement-amount-input").value = String(prefillEdge.amount);
        } else {
            el("settlement-payer-select").value = String(members[0].userId);
            el("settlement-payee-select").value = String(members[1].userId);
            el("settlement-amount-input").value = "";
        }

        updateUpiPreview();
        updateSettlementModeHint();
        el("settlement-modal").showModal();
    }

    function updateUpiPreview() {
        const members = state.dashboard?.members || [];
        const payeeId = Number(el("settlement-payee-select").value);
        const amount = Number(el("settlement-amount-input").value || 0);
        const payee = members.find((m) => m.userId === payeeId);
        const box = el("upi-preview-box");

        if (!payee || !payee.upiId) {
            box.classList.add("hidden");
            el("upi-qr-panel").classList.add("hidden");
            el("upi-qr-code").replaceChildren();
            return;
        }

        const params = new URLSearchParams({
            pa: payee.upiId,
            pn: payee.name,
            cu: "INR",
            tn: `ZeroSum group ${state.groupId} settlement`
        });
        if (amount > 0) {
            params.set("am", amount.toFixed(2));
        }
        const upiLink = `upi://pay?${params.toString()}`;
        box.innerHTML = `
            <div>
                <strong>Payee UPI:</strong> <span class="mono">${escapeHtml(payee.upiId)}</span>
            </div>
            <a class="btn btn-ghost" href="${escapeHtml(upiLink)}">Open UPI App</a>
        `;
        box.classList.remove("hidden");

        const qrPanel = el("upi-qr-panel");
        const qrTarget = el("upi-qr-code");
        qrTarget.replaceChildren();
        if (window.QRCode) {
            el("upi-qr-caption").textContent = "Scan with a UPI app to pay.";
            new window.QRCode(qrTarget, {
                text: upiLink,
                width: 180,
                height: 180,
                colorDark: "#07111f",
                colorLight: "#ffffff",
                correctLevel: window.QRCode.CorrectLevel.M
            });
            qrPanel.classList.remove("hidden");
        } else {
            el("upi-qr-caption").textContent = "QR generation is unavailable. Use the UPI payment link above.";
            qrPanel.classList.remove("hidden");
        }
    }

    function updateSettlementModeHint() {
        const hint = el("settlement-mode-hint");
        const submit = el("settlement-form").querySelector('[type="submit"]');
        if (state.demoMode) {
            el("settlement-mode-label").textContent = "Demo sandbox";
            hint.textContent = "Demo sandbox is on: confirming a pending payment only simulates receipt; no money is moved.";
            submit.textContent = "Create Demo Settlement";
        } else {
            el("settlement-mode-label").textContent = "UPI handoff";
            hint.textContent = "UPI handoff mode: the link opens your UPI app. This prototype cannot verify a payment, so demo confirmation is disabled.";
            submit.textContent = "Create Pending Settlement";
        }
    }

    async function submitSettlementForm(event) {
        event.preventDefault();
        const payerId = Number(el("settlement-payer-select").value);
        const payeeId = Number(el("settlement-payee-select").value);
        const amount = Number(el("settlement-amount-input").value);
        const utrNumber = el("settlement-utr-input").value.trim() || null;

        try {
            await apiRequest("/api/settlements", {
                method: "POST",
                body: JSON.stringify({
                    groupId: state.groupId,
                    payerId,
                    payeeId,
                    amount,
                    utrNumber
                })
            });
            showToast("Pending settlement initiated.", "success");
            el("settlement-modal").close();
            await loadDashboard(state.groupId);
        } catch (err) {
            showToast(err.message, "error");
        }
    }

    function openConfirmSettlementModal(settlement) {
        el("confirm-settlement-id").value = String(settlement.id);
        el("confirm-settlement-summary").textContent =
            `${settlement.payerName} → ${settlement.payeeName} (${formatInr(settlement.amount)})`;
        el("confirm-utr-input").value = settlement.utrNumber || "";
        el("confirm-settlement-modal").showModal();
    }

    async function submitConfirmSettlementForm(event) {
        event.preventDefault();
        const id = el("confirm-settlement-id").value;
        const utrNumber = el("confirm-utr-input").value.trim() || null;

        try {
            await apiRequest(`/api/settlements/${encodeURIComponent(id)}/confirm`, {
                method: "POST",
                body: JSON.stringify({ utrNumber })
            });
            showToast(`Settlement #${id} confirmed and posted to ledger.`, "success");
            el("confirm-settlement-modal").close();
            await loadDashboard(state.groupId);
        } catch (err) {
            showToast(err.message, "error");
        }
    }

    function bindEvents() {
        el("demo-mode-toggle").checked = state.demoMode;
        el("demo-mode-toggle").addEventListener("change", (event) => {
            state.demoMode = event.target.checked;
            window.localStorage.setItem("zerosum-demo-mode", String(state.demoMode));
            updateSettlementModeHint();
            if (state.dashboard) {
                renderSettlements(state.dashboard.settlements || []);
            }
        });

        el("load-group-btn").addEventListener("click", () => {
            const id = Number(el("group-id-input").value);
            if (id > 0) {
                loadDashboard(id);
            }
        });

        el("group-id-input").addEventListener("keydown", (event) => {
            if (event.key === "Enter") {
                const id = Number(el("group-id-input").value);
                if (id > 0) {
                    loadDashboard(id);
                }
            }
        });

        el("open-expense-modal-btn").addEventListener("click", () => openExpenseModal());
        el("open-settlement-modal-btn").addEventListener("click", () => openSettlementModal());

        document.querySelectorAll("[data-close-modal]").forEach((btn) => {
            btn.addEventListener("click", () => {
                const modalId = btn.getAttribute("data-close-modal");
                el(modalId)?.close();
            });
        });

        document.querySelectorAll("[data-split-mode]").forEach((btn) => {
            btn.addEventListener("click", () => {
                setSplitMode(btn.getAttribute("data-split-mode"));
            });
        });

        el("expense-amount-input").addEventListener("input", updateCustomSplitHint);
        el("split-participants-list").addEventListener("input", updateCustomSplitHint);
        el("split-participants-list").addEventListener("change", updateCustomSplitHint);

        el("settlement-payee-select").addEventListener("change", updateUpiPreview);
        el("settlement-amount-input").addEventListener("input", updateUpiPreview);

        el("expense-form").addEventListener("submit", submitExpenseForm);
        el("settlement-form").addEventListener("submit", submitSettlementForm);
        el("confirm-settlement-form").addEventListener("submit", submitConfirmSettlementForm);
        updateSettlementModeHint();
    }

    document.addEventListener("DOMContentLoaded", () => {
        bindEvents();
        loadDashboard(state.groupId);
    });
})();
