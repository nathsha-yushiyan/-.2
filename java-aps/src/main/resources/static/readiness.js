(() => {
    'use strict';

    const RISK = {
        OVERDUE: ['准备 / 交期逾期', 'red'],
        URGENT: ['紧急', 'amber'],
        SOON: ['临近交期', 'blue'],
        NOT_READY: ['未齐套', 'amber'],
        READY: ['已齐套', 'green'],
        DONE: ['已结束', 'gray']
    };
    const ORDER_STATUS = {
        OPEN: '已创建 / 待排产',
        IN_PROGRESS: '生产中',
        COMPLETED: '已完成',
        CANCELLED: '已取消'
    };
    const state = {
        page: 1,
        size: 50,
        meta: null,
        items: [],
        requestSeq: 0
    };
    const el = {};

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        ['filterForm', 'filterKeyword', 'filterOrderId', 'filterLine', 'filterStatus',
            'filterRisk', 'filterSize', 'resetBtn', 'refreshBtn', 'releaseNotice',
            'readinessStats', 'readinessRows', 'resultSummary', 'readinessPager']
            .forEach(id => el[id] = document.getElementById(id));

        const params = new URLSearchParams(location.search);
        el.filterOrderId.value = positive(params.get('orderId')) || '';
        el.filterKeyword.value = params.get('keyword') || params.get('productionNo') || '';
        if (['ACTIVE', 'ALL', 'OPEN', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED'].includes(params.get('status'))) {
            el.filterStatus.value = params.get('status');
        }
        if (['OVERDUE', 'URGENT', 'SOON', 'NOT_READY', 'READY', 'DONE'].includes(params.get('risk'))) {
            el.filterRisk.value = params.get('risk');
        }

        el.filterForm.addEventListener('submit', event => {
            event.preventDefault();
            state.page = 1;
            state.size = Number(el.filterSize.value) || 50;
            syncUrl();
            load();
        });
        el.resetBtn.addEventListener('click', resetFilters);
        el.refreshBtn.addEventListener('click', () => load());
        el.readinessRows.addEventListener('click', event => {
            const button = event.target.closest('button[data-action="edit"]');
            if (!button) return;
            const order = state.items.find(item => item.orderId === Number(button.dataset.id));
            if (order) openEditDialog(order);
        });

        const user = await Aps.whenUserReady();
        if (!user) return;
        await loadMeta();
        await load();
    }

    async function loadMeta() {
        try {
            state.meta = await Aps.api('/api/readiness/meta');
            const lines = state.meta.lines || [];
            el.filterLine.innerHTML = '<option value="">全部可访问产线</option>' + lines.map(line =>
                `<option value="${Aps.esc(line.code)}">${Aps.esc(line.name || line.code)} · ${Aps.esc(line.code)}</option>`).join('');
        } catch (error) {
            Aps.toast(error.message, 'warn');
        }
    }

    function currentQuery() {
        const orderIdText = el.filterOrderId.value.trim();
        const orderId = orderIdText ? Number(orderIdText) : null;
        if (orderIdText && (!Number.isInteger(orderId) || orderId <= 0)) {
            throw new Error('订单 ID 必须是正整数');
        }
        const params = new URLSearchParams({
            page: String(state.page),
            size: String(state.size),
            status: el.filterStatus.value
        });
        const values = {
            keyword: el.filterKeyword.value.trim(),
            orderId,
            lineCode: el.filterLine.value,
            risk: el.filterRisk.value
        };
        Object.entries(values).forEach(([key, value]) => {
            if (value !== null && value !== '') params.set(key, String(value));
        });
        return params;
    }

    async function load() {
        let query;
        try {
            query = currentQuery();
        } catch (error) {
            Aps.toast(error.message, 'warn');
            return;
        }
        const seq = ++state.requestSeq;
        el.refreshBtn.disabled = true;
        try {
            const data = await Aps.api(`/api/readiness?${query}`);
            if (seq !== state.requestSeq) return;
            state.items = data.items || [];
            state.page = data.page;
            state.size = data.size;
            render(data);
        } catch (error) {
            if (seq === state.requestSeq) {
                el.readinessRows.innerHTML = `<tr><td colspan="9" class="empty">${Aps.esc(error.message)}</td></tr>`;
                el.resultSummary.textContent = '读取失败';
                Aps.toast(error.message, 'warn');
            }
        } finally {
            if (seq === state.requestSeq) el.refreshBtn.disabled = false;
        }
    }

    function render(data) {
        el.releaseNotice.textContent = data.releaseNotice
            || '齐套结果仅用于标识和预警；当前没有强制阻止排产、发布或下发，现场仍需人工核对。';
        const summary = data.summary || {};
        const stats = [
            ['当前范围订单', summary.total, `第 ${data.page} / ${Math.max(1, data.pages)} 页`],
            ['已齐套', summary.ready, `未齐套 ${summary.notReady || 0} 单`],
            ['准备逾期', summary.preparationOverdue, '要求完成时间已过且条件未完成'],
            ['交期逾期', summary.deliveryOverdue, '已超过客户承诺交期'],
            ['交期紧急', summary.dueUrgent, `${data.urgentDays} 天内到期`],
            ['交期临近', summary.dueSoon, `${data.warningDays} 天内到期`]
        ];
        el.readinessStats.innerHTML = stats.map(([label, value, foot]) =>
            `<article class="card ops-stat"><div class="label">${Aps.esc(label)}</div>
             <div class="value">${Aps.fmtNumber(value)}</div><div class="foot">${Aps.esc(foot)}</div></article>`).join('');
        el.resultSummary.textContent = `共 ${data.total} 单；生成于 ${Aps.fmtDateTime(data.generatedAt)}；准备期限 ${data.preparationDays} 天`;

        if (!state.items.length) {
            el.readinessRows.innerHTML = '<tr><td colspan="9" class="empty">当前筛选条件下没有可访问的订单。若从预警进入，请核对订单 ID 与产线权限。</td></tr>';
        } else {
            const canEdit = Boolean(state.meta?.editAllowed);
            el.readinessRows.innerHTML = state.items.map(order => {
                const risk = RISK[order.risk] || [order.risk || '待核查', 'gray'];
                const owner = order.ownerPersonName
                    ? `${order.ownerPersonName}${order.ownerPersonCode ? `（${order.ownerPersonCode}）` : ''}`
                    : (order.ownerPersonCode || '未指定');
                const inspection = !order.incomingInspectionRequired
                    ? Aps.pill('无需来料检验', 'gray')
                    : order.incomingInspectionCompletedAt
                        ? Aps.pill('已完成', 'green')
                        : Aps.pill('待完成', 'amber');
                const edit = canEdit
                    ? `<button class="btn small" type="button" data-action="edit" data-id="${order.orderId}">更新准备情况</button>`
                    : '<span class="ops-sub">仅查看</span>';
                return `<tr>
                    <td><b>${Aps.esc(order.productionNo || `#${order.orderId}`)}</b>
                        <div class="ops-sub">${Aps.esc(order.customerOrderNo || '无客户采购单号')}</div>
                        <div class="ops-sub">${Aps.esc(order.productName || '')}</div>
                        <div class="ops-sub">${Aps.esc(ORDER_STATUS[order.orderStatus] || order.orderStatus || '')}</div></td>
                    <td>${Aps.esc(order.lineName || order.lineCode || '—')}
                        <div class="ops-sub">${Aps.esc(order.lineCode || '')}</div>
                        <div class="ops-sub">数量 ${Aps.fmtNumber(order.qty)}</div></td>
                    <td>${Aps.fmtDateTime(order.dueAt)}
                        <div class="ops-sub">${dueText(order)}</div></td>
                    <td>${readyCell(order.materialReady, order.materialRequiredAt, order.materialCompletedAt)}</td>
                    <td>${readyCell(order.programReady, order.programRequiredAt, order.programCompletedAt)}</td>
                    <td>${inspection}
                        <div class="ops-sub">完成 ${Aps.fmtDateTime(order.incomingInspectionCompletedAt)}</div></td>
                    <td>${Aps.esc(owner)}<div class="ops-sub">${Aps.esc(order.missingReason || '未登记缺料原因')}</div></td>
                    <td>${Aps.pill(risk[0], risk[1])}
                        ${order.releaseBlocked ? '<div class="ops-sub">后端标记需核对</div>' : ''}</td>
                    <td><div class="ops-actions">${edit}</div></td>
                </tr>`;
            }).join('');
        }
        Aps.renderPager(el.readinessPager, data, page => {
            state.page = page;
            load();
        });
    }

    function readyCell(ready, requiredAt, completedAt) {
        return `${Aps.pill(ready ? '已齐 / 已完成' : '未齐 / 未完成', ready ? 'green' : 'amber')}
            <div class="ops-sub">要求 ${Aps.fmtDateTime(requiredAt)}</div>
            <div class="ops-sub">完成 ${Aps.fmtDateTime(completedAt)}</div>`;
    }

    function dueText(order) {
        if (['COMPLETED', 'CANCELLED'].includes(order.orderStatus)) return '订单已结束';
        if (order.deliveryOverdue) return `交期已逾期 ${Math.max(0, -Number(order.daysToDue || 0))} 天`;
        if (order.daysToDue != null) return `距交期 ${order.daysToDue} 天`;
        return order.preparationOverdue ? '准备工作已逾期' : '—';
    }

    function resetFilters() {
        ['filterKeyword', 'filterOrderId', 'filterLine', 'filterRisk'].forEach(id => el[id].value = '');
        el.filterStatus.value = 'ACTIVE';
        el.filterSize.value = '50';
        state.page = 1;
        state.size = 50;
        syncUrl(true);
        load();
    }

    function syncUrl(clear) {
        const url = new URL(location.href);
        const orderId = clear ? '' : el.filterOrderId.value.trim();
        if (orderId) url.searchParams.set('orderId', orderId);
        else url.searchParams.delete('orderId');
        url.searchParams.delete('productionNo');
        history.replaceState({}, '', url);
    }

    function openEditDialog(order) {
        const people = [...(state.meta?.people || [])];
        if (order.ownerPersonCode && !people.some(person => person.code === order.ownerPersonCode)) {
            people.unshift({code: order.ownerPersonCode, name: order.ownerPersonName || '当前责任人'});
        }
        const personOptions = '<option value="">未指定责任人</option>' + people.map(person =>
            `<option value="${Aps.esc(person.code)}" ${person.code === order.ownerPersonCode ? 'selected' : ''}>${Aps.esc(person.name || person.code)} · ${Aps.esc(person.code)}</option>`).join('');
        const content = Aps.openModal(`更新准备情况 · ${order.productionNo || `#${order.orderId}`}`, `
            <form id="readinessForm">
                <div class="ops-notice ops-sub">${Aps.esc(order.productName || '')}；客户交期 ${Aps.fmtDateTime(order.dueAt)}。留空的要求时间按后端既有规则保留或计算。</div>
                <div class="ops-inline-fields">
                    <label class="ops-check-field"><input type="checkbox" name="materialReady" ${order.materialReady ? 'checked' : ''}>物料已齐套</label>
                    <label class="form-field"><span>物料要求完成时间</span><input class="input" type="datetime-local" name="materialRequiredAt" value="${Aps.toDateTimeInput(order.materialRequiredAt)}"></label>
                    <label class="form-field"><span>物料实际完成时间</span><input class="input" type="datetime-local" name="materialCompletedAt" value="${Aps.toDateTimeInput(order.materialCompletedAt)}"></label>
                    <label class="ops-check-field"><input type="checkbox" name="programReady" ${order.programReady ? 'checked' : ''}>加工程序已就绪</label>
                    <label class="form-field"><span>程序要求完成时间</span><input class="input" type="datetime-local" name="programRequiredAt" value="${Aps.toDateTimeInput(order.programRequiredAt)}"></label>
                    <label class="form-field"><span>程序实际完成时间</span><input class="input" type="datetime-local" name="programCompletedAt" value="${Aps.toDateTimeInput(order.programCompletedAt)}"></label>
                    <label class="ops-check-field"><input type="checkbox" name="incomingInspectionRequired" ${order.incomingInspectionRequired ? 'checked' : ''}>需要来料检验</label>
                    <label class="ops-check-field"><input type="checkbox" name="incomingInspectionCompleted" ${order.incomingInspectionCompletedAt ? 'checked' : ''}>来料检验已完成</label>
                    <label class="form-field"><span>来料检验完成时间</span><input class="input" type="datetime-local" name="incomingInspectionCompletedAt" value="${Aps.toDateTimeInput(order.incomingInspectionCompletedAt)}"></label>
                    <label class="form-field"><span>责任人</span><select class="select" name="ownerPersonCode">${personOptions}</select></label>
                </div>
                <label class="form-field" style="margin-top:12px"><span>缺料 / 未就绪原因（最多 512 字）</span>
                    <textarea class="input" name="missingReason" rows="3" maxlength="512">${Aps.esc(order.missingReason || '')}</textarea></label>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="readinessForm">保存准备情况</button>`);

        const form = content.querySelector('#readinessForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '保存中…');
            const payload = {
                materialReady: form.elements.materialReady.checked,
                materialRequiredAt: dateTimeValue(form.elements.materialRequiredAt.value),
                materialCompletedAt: form.elements.materialReady.checked
                    ? dateTimeValue(form.elements.materialCompletedAt.value) : null,
                programReady: form.elements.programReady.checked,
                programRequiredAt: dateTimeValue(form.elements.programRequiredAt.value),
                programCompletedAt: form.elements.programReady.checked
                    ? dateTimeValue(form.elements.programCompletedAt.value) : null,
                incomingInspectionRequired: form.elements.incomingInspectionRequired.checked,
                incomingInspectionCompleted: form.elements.incomingInspectionCompleted.checked,
                incomingInspectionCompletedAt: form.elements.incomingInspectionCompleted.checked
                    ? dateTimeValue(form.elements.incomingInspectionCompletedAt.value) : null,
                ownerPersonCode: form.elements.ownerPersonCode.value || null,
                missingReason: form.elements.missingReason.value.trim()
            };
            try {
                await Aps.api(`/api/readiness/orders/${order.orderId}`, {
                    method: 'PUT', body: JSON.stringify(payload)
                });
                Aps.closeModal();
                Aps.toast('准备情况已保存', 'success');
                await load();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    function dateTimeValue(value) {
        return value || null;
    }

    function positive(value) {
        const number = Number(value);
        return Number.isInteger(number) && number > 0 ? number : 0;
    }
})();
