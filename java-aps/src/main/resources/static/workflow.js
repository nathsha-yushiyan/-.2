(() => {
    'use strict';

    const TYPES = {
        URGENT: ['急单', 'red'],
        OVERTIME: ['加班', 'amber'],
        WORKTIME: ['工时调整', 'blue'],
        DUE_CHANGE: ['交期变更', 'purple']
    };
    const STATUSES = {
        PENDING: ['待审批', 'amber'],
        APPROVED: ['已批准', 'green'],
        REJECTED: ['已驳回', 'red'],
        CANCELLED: ['已取消', 'gray']
    };
    const CREATE_PERMISSION = {
        URGENT: 'order:edit',
        OVERTIME: 'exception:edit',
        WORKTIME: 'process:edit',
        DUE_CHANGE: 'order:edit'
    };
    const DECIDE_PERMISSION = {
        URGENT: 'urgent:decide',
        OVERTIME: 'overtime:approve',
        WORKTIME: 'worktime:approve',
        DUE_CHANGE: 'due:change'
    };
    const RESOURCE_TYPES = {
        ALL: '全厂',
        EQUIPMENT: '设备',
        PERSON: '人员',
        GROUP: '班组'
    };
    const FIELD_LABELS = {
        urgentLevel: '急单级别', dueAt: '客户承诺交期', internalDueAt: '内部完工截止',
        shippingBufferMinutes: '发货缓冲', setupMinutes: '准备工时', unitMinutes: '单件工时',
        startAt: '开始时间', endAt: '结束时间', resourceType: '资源类型',
        resourceCode: '资源编码', orderOperationId: '工序 ID'
    };

    const state = {user: null, requests: []};
    const el = {};

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        ['refreshBtn', 'createArea', 'statusFilter', 'typeFilter', 'requestRows', 'requestSummary']
            .forEach(id => el[id] = document.getElementById(id));
        el.refreshBtn.addEventListener('click', load);
        el.statusFilter.addEventListener('change', load);
        el.typeFilter.addEventListener('change', load);
        state.user = await Aps.whenUserReady();
        if (!state.user) return;
        document.getElementById('planFlowLink').hidden = !['plan:submit', 'plan:approve', 'plan:sign', 'schedule:publish']
            .some(permission => Aps.hasPermission(permission));
        renderCreateButtons();
        const params = new URLSearchParams(location.search);
        const requestedType = params.get('type');
        const validType = requestedType && TYPES[requestedType]
            && [...el.typeFilter.options].some(option => option.value === requestedType);
        if (validType) el.typeFilter.value = requestedType;
        await load();
        const targetOrderId = Number(params.get('orderId'));
        if (validType && targetOrderId > 0) {
            if (Aps.hasPermission(CREATE_PERMISSION[requestedType])) {
                await openCreate(requestedType, targetOrderId);
            } else {
                Aps.toast('当前账号没有发起该类申请的权限', 'warn');
            }
        }
    }

    async function load() {
        el.refreshBtn.disabled = true;
        const query = new URLSearchParams({limit: '100'});
        if (el.statusFilter.value) query.set('status', el.statusFilter.value);
        if (el.typeFilter.value) query.set('requestType', el.typeFilter.value);
        try {
            state.requests = await Aps.api(`/api/workflow/requests?${query}`);
            renderRequests();
        } catch (error) {
            el.requestRows.innerHTML = `<tr><td colspan="6" class="empty">${Aps.esc(error.message)}</td></tr>`;
            el.requestSummary.textContent = '读取失败';
        } finally {
            el.refreshBtn.disabled = false;
        }
    }

    function renderCreateButtons() {
        const buttons = Object.entries(CREATE_PERMISSION)
            .filter(([, permission]) => Aps.hasPermission(permission))
            .map(([type]) => `<button class="btn small" type="button" data-create="${type}">新建${TYPES[type][0]}申请</button>`);
        el.createArea.innerHTML = buttons.join('');
        el.createArea.querySelectorAll('button[data-create]').forEach(button => {
            button.addEventListener('click', () => openCreate(button.dataset.create));
        });
    }

    function renderRequests() {
        el.requestSummary.textContent = `显示最近 ${state.requests.length} 条当前账号可见申请；审批权限按申请类型分别校验`;
        if (!state.requests.length) {
            el.requestRows.innerHTML = '<tr><td colspan="6" class="empty">没有符合条件的申请</td></tr>';
            return;
        }
        el.requestRows.innerHTML = state.requests.map(request => {
            const type = TYPES[request.requestType] || [request.requestType, 'gray'];
            const status = STATUSES[request.status] || [request.status, 'gray'];
            const canDecide = request.status === 'PENDING'
                && Aps.hasPermission(DECIDE_PERMISSION[request.requestType]);
            const canCancel = request.status === 'PENDING'
                && state.user && request.requestedBy === state.user.id;
            return `<tr>
                <td><b>${Aps.esc(request.title)}</b>
                    <div class="cell-sub">${Aps.esc(request.requestNo)}</div></td>
                <td>${Aps.pill(type[0], type[1])}</td>
                <td>${Aps.esc(describeRequest(request))}</td>
                <td>${Aps.esc(request.requestedByName || `账号 #${request.requestedBy}`)}
                    <div class="cell-sub">${Aps.fmtDateTime(request.createdAt)}</div></td>
                <td>${Aps.pill(status[0], status[1])}
                    <div class="cell-sub">${request.decidedByName
                        ? `${Aps.esc(request.decidedByName)} · ${Aps.fmtDateTime(request.decidedAt)}`
                        : '尚未处理'}</div></td>
                <td><div class="row-actions">
                    <button class="btn small" type="button" data-action="detail" data-id="${request.id}">详情</button>
                    ${canDecide ? `<button class="btn small primary" type="button" data-action="approve" data-id="${request.id}">批准</button>
                    <button class="btn small danger" type="button" data-action="reject" data-id="${request.id}">驳回</button>` : ''}
                    ${canCancel ? `<button class="btn small" type="button" data-action="cancel" data-id="${request.id}">取消申请</button>` : ''}
                </div></td>
            </tr>`;
        }).join('');
        el.requestRows.querySelectorAll('button[data-action]').forEach(button => {
            button.addEventListener('click', () => {
                const request = state.requests.find(item => item.id === Number(button.dataset.id));
                if (!request) return;
                if (button.dataset.action === 'detail') openDetail(request);
                if (button.dataset.action === 'approve') openDecision(request, true);
                if (button.dataset.action === 'reject') openDecision(request, false);
                if (button.dataset.action === 'cancel') openCancel(request);
            });
        });
    }

    function describeRequest(request) {
        const payload = request.payload || {};
        const requested = payload.requested || {};
        if (request.requestType === 'URGENT') {
            return `${payload.productionNo || request.entityId}：级别 ${requested.urgentLevel ?? '—'}`;
        }
        if (request.requestType === 'DUE_CHANGE') {
            return `${payload.productionNo || request.entityId}：${Aps.fmtDateTime(requested.dueAt)}`;
        }
        if (request.requestType === 'WORKTIME') {
            return `${payload.productionNo || request.entityId} / ${payload.operationName || '工序'}：`
                + `准备 ${requested.setupMinutes ?? '—'} 分，单件 ${requested.unitMinutes ?? '—'} 分`;
        }
        const resource = RESOURCE_TYPES[payload.resourceType] || payload.resourceType || '资源';
        const code = payload.resourceCode ? ` ${payload.resourceCode}` : '';
        return `${resource}${code}：${Aps.fmtDateTime(requested.startAt)} 至 ${Aps.fmtDateTime(requested.endAt)}`;
    }

    async function openDetail(summary) {
        let request;
        try {
            request = await Aps.api(`/api/workflow/requests/${summary.id}`);
        } catch (error) {
            Aps.toast(error.message, 'warn');
            return;
        }
        const payload = request.payload || {};
        const actions = request.actions || [];
        const actionRows = actions.map(action => `<tr>
            <td>${Aps.esc(action.actorName || `账号 #${action.actorUserId}`)}</td>
            <td>${Aps.esc(actionLabel(action.action))}<div class="cell-sub">${Aps.fmtDateTime(action.createdAt)}</div></td>
            <td>${Aps.esc(action.comment || '—')}${action.detail
                ? `<div class="cell-sub">${Aps.esc(formatFlatObject(action.detail))}</div>` : ''}</td>
        </tr>`).join('');
        const body = `
            <div class="form-grid">
                <label class="form-field full"><span>申请原因</span>
                    <div class="form-static">${Aps.esc(payload.reason || '—')}</div></label>
                <label class="form-field"><span>申请人</span>
                    <div class="form-static">${Aps.esc(request.requestedByName || request.requestedBy)}</div></label>
                <label class="form-field"><span>当前状态</span>
                    <div class="form-static">${Aps.esc((STATUSES[request.status] || [request.status])[0])}</div></label>
            </div>
            <h3 class="section-title">原值与申请值</h3>
            ${renderChangeTable(payload)}
            ${request.requestType === 'URGENT' ? urgentImpactSection() : ''}
            <h3 class="section-title">流转记录</h3>
            <div class="table-wrap"><table class="data-table">
                <thead><tr><th>处理人</th><th>动作 / 时间</th><th>意见与实际结果</th></tr></thead>
                <tbody>${actionRows || '<tr><td colspan="3" class="empty">暂无记录</td></tr>'}</tbody>
            </table></div>`;
        const content = Aps.openModal(`${request.title} · ${request.requestNo}`, body,
            '<button class="btn" type="button" data-modal-close>关闭</button>');
        const impactButton = content.querySelector('button[data-impact]');
        if (impactButton) {
            impactButton.addEventListener('click', () => loadUrgentImpact(content,
                Number(payload.orderId || request.entityId),
                Number((payload.requested || {}).urgentLevel || 1)));
        }
    }

    function urgentImpactSection() {
        const canRun = Aps.hasPermission('order:edit') || Aps.hasPermission('urgent:decide');
        return `<h3 class="section-title">急单影响试排</h3>
            <div class="form-grid">
                <div class="form-field full">
                    ${canRun ? '<button class="btn" type="button" data-impact>按当前数据重新试排</button>'
                        : '<div class="form-static">需要订单编辑或急单审批权限才能试排。</div>'}
                    <div class="form-static" data-impact-result style="margin-top:8px">
                        试排只用于比较影响，不会修改订单或生成正式计划版本。
                    </div>
                </div>
            </div>`;
    }

    function renderChangeTable(payload) {
        const before = payload.before || {};
        const requested = payload.requested || {};
        if (!Object.keys(before).length && !Object.keys(requested).length) {
            return '<div class="empty">无变更字段</div>';
        }
        const keys = [...new Set([...Object.keys(before), ...Object.keys(requested)])];
        const rows = keys.map(key => `<tr>
            <td>${Aps.esc(FIELD_LABELS[key] || key)}</td>
            <td>${Aps.esc(formatField(key, before[key]))}</td>
            <td>${Aps.esc(formatField(key, requested[key]))}</td>
        </tr>`).join('');
        return `<div class="table-wrap"><table class="data-table">
            <thead><tr><th>字段</th><th>原值</th><th>申请值 / 批准结果</th></tr></thead>
            <tbody>${rows}</tbody></table></div>`;
    }

    function openDecision(request, approved) {
        const title = `${approved ? '批准' : '驳回'}：${request.title}`;
        const body = `<form id="decisionForm"><div class="form-grid">
            <label class="form-field full"><span>${approved ? '审批意见' : '驳回原因 *'}</span>
                <textarea class="input" name="comment" rows="4" maxlength="1024"
                    ${approved ? '' : 'required'} placeholder="${approved ? '可填写审批说明' : '请说明驳回原因'}"></textarea></label>
            <div class="form-error full" data-form-error hidden></div>
        </div></form>`;
        const footer = `<button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn ${approved ? 'primary' : 'danger'}" type="submit" form="decisionForm">确认${approved ? '批准' : '驳回'}</button>`;
        const content = Aps.openModal(title, body, footer);
        const form = content.querySelector('#decisionForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            const submit = content.querySelector('button[type="submit"]');
            Aps.clearFormErrors(content);
            Aps.setBusy(submit, true, '处理中…');
            try {
                await Aps.api(`/api/workflow/requests/${request.id}/${approved ? 'approve' : 'reject'}`, {
                    method: 'POST',
                    body: JSON.stringify({comment: form.elements.comment.value.trim() || null})
                });
                Aps.closeModal();
                Aps.toast('审批结果已保存', 'ok');
                await load();
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(submit, false);
            }
        });
    }

    function openCancel(request) {
        const body = `<form id="cancelForm">
            <label class="form-field full"><span>取消原因 *</span>
                <textarea class="input" name="comment" rows="4" maxlength="1024" required
                    placeholder="说明不再需要本次申请的原因"></textarea></label>
            <div class="form-error full" data-form-error hidden></div>
        </form>`;
        const footer = `<button class="btn" type="button" data-modal-close>返回</button>
            <button class="btn danger" type="submit" form="cancelForm">确认取消申请</button>`;
        const content = Aps.openModal(`取消${TYPES[request.requestType][0]}申请`, body, footer);
        const form = content.querySelector('#cancelForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            const submit = content.querySelector('button[type="submit"]');
            Aps.clearFormErrors(content);
            Aps.setBusy(submit, true, '取消中…');
            try {
                await Aps.api(`/api/workflow/requests/${request.id}/cancel`, {
                    method: 'POST',
                    body: JSON.stringify({comment: form.elements.comment.value.trim()})
                });
                Aps.closeModal();
                Aps.toast('申请已取消', 'ok');
                await load();
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(submit, false);
            }
        });
    }

    function newRequestKey() {
        if (globalThis.crypto && typeof globalThis.crypto.randomUUID === 'function') {
            return `wf_${globalThis.crypto.randomUUID()}`;
        }
        const bytes = new Uint8Array(16);
        if (globalThis.crypto && typeof globalThis.crypto.getRandomValues === 'function') {
            globalThis.crypto.getRandomValues(bytes);
        } else {
            for (let index = 0; index < bytes.length; index += 1) {
                bytes[index] = Math.floor(Math.random() * 256);
            }
        }
        return `wf_${Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('')}`;
    }

    async function openCreate(type, targetOrderId = null) {
        let options;
        try {
            options = await Aps.api(`/api/workflow/requests/options?requestType=${type}&limit=50`);
        } catch (error) {
            Aps.toast(error.message, 'warn');
            return;
        }
        const isOrder = type !== 'OVERTIME';
        const requestKey = newRequestKey();
        const body = `<form id="createForm"><div class="form-grid">
            ${isOrder ? orderFormHtml(type) : overtimeFormHtml(options)}
            <label class="form-field full"><span>申请原因 *</span>
                <textarea class="input" name="reason" rows="3" maxlength="1024" required
                    placeholder="说明现场原因、影响和期望处理时间"></textarea></label>
            <div class="form-error full" data-form-error hidden></div>
        </div></form>`;
        const content = Aps.openModal(`新建${TYPES[type][0]}申请`, body, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="createForm">提交审批</button>`);
        const form = content.querySelector('#createForm');

        if (isOrder) {
            const orderSelect = form.elements.orderId;
            const searchButton = form.querySelector('button[data-search]');
            const refreshOrders = async keyword => {
                searchButton.disabled = true;
                try {
                    const result = await Aps.api(`/api/workflow/requests/options?requestType=${type}`
                        + `&limit=50&keyword=${encodeURIComponent(keyword || '')}`);
                    options.orders = result.orders;
                    orderSelect.innerHTML = orderOptionsHtml(options.orders);
                    updateOrderDetails();
                } catch (error) {
                    Aps.showFormError(content, error);
                } finally {
                    searchButton.disabled = false;
                }
            };
            const updateOrderDetails = () => {
                const order = options.orders.find(item => item.id === Number(orderSelect.value));
                form.querySelector('[data-order-meta]').textContent = order
                    ? `${order.lineCode || '未分配产线'} · 当前交期 ${Aps.fmtDateTime(order.dueAt)} · 内部截止 ${Aps.fmtDateTime(order.internalDueAt)} · 急单级别 ${order.urgentLevel}`
                    : '请选择订单';
                if (type === 'WORKTIME') {
                    const operationSelect = form.elements.orderOperationId;
                    operationSelect.innerHTML = order && order.operations.length
                        ? order.operations.map(operation => `<option value="${operation.id}">#${operation.seqNo} ${Aps.esc(operation.operationName)}（准备 ${operation.setupMinutes} / 单件 ${operation.unitMinutes}）</option>`).join('')
                        : '<option value="">该订单没有工序</option>';
                    updateOperationMinutes();
                }
                if (type === 'URGENT' && order) {
                    form.elements.urgentLevel.value = Math.min(10, Math.max(1, order.urgentLevel + 1));
                }
            };
            const updateOperationMinutes = () => {
                const order = options.orders.find(item => item.id === Number(orderSelect.value));
                const operation = order && order.operations.find(item =>
                    item.id === Number(form.elements.orderOperationId.value));
                if (!operation) return;
                form.elements.setupMinutes.value = operation.setupMinutes;
                form.elements.unitMinutes.value = operation.unitMinutes;
            };
            searchButton.addEventListener('click', () => refreshOrders(form.elements.keyword.value.trim()));
            orderSelect.addEventListener('change', updateOrderDetails);
            if (type === 'WORKTIME') {
                form.elements.orderOperationId.addEventListener('change', updateOperationMinutes);
            }
            if (type === 'URGENT') {
                const impactButton = form.querySelector('button[data-impact]');
                impactButton.addEventListener('click', () => loadUrgentImpact(content,
                    Number(orderSelect.value), Number(form.elements.urgentLevel.value)));
                const invalidateImpact = () => {
                    form.querySelector('[data-impact-result]').textContent = '订单或急单级别已变化，请重新试排。';
                };
                orderSelect.addEventListener('change', invalidateImpact);
                form.elements.urgentLevel.addEventListener('input', invalidateImpact);
            }
            orderSelect.innerHTML = orderOptionsHtml(options.orders);
            if (targetOrderId && !options.orders.some(item => item.id === targetOrderId)) {
                orderSelect.innerHTML = '<option value="">正在定位链接中的订单…</option>';
                try {
                    const targetDetail = await Aps.api(`/api/orders/${targetOrderId}`);
                    if (targetDetail.status === 'COMPLETED' || targetDetail.status === 'CANCELLED') {
                        throw new Error('该订单已完成或已取消，不能再发起该类申请');
                    }
                    const result = await Aps.api(`/api/workflow/requests/options?requestType=${type}`
                        + `&limit=50&keyword=${encodeURIComponent(targetDetail.productionNo)}`);
                    const target = result.orders.find(item => item.id === targetOrderId);
                    if (!target) {
                        throw new Error('未在可申请订单中找到该订单，可能已关闭或不在当前账号的数据范围内');
                    }
                    options.orders = result.orders;
                    orderSelect.innerHTML = orderOptionsHtml(options.orders);
                    form.elements.keyword.value = targetDetail.productionNo;
                } catch (error) {
                    orderSelect.innerHTML = '<option value="">未定位到目标订单，请手动搜索</option>';
                    Aps.showFormError(content, error);
                }
            }
            if (targetOrderId && options.orders.some(item => item.id === targetOrderId)) {
                orderSelect.value = String(targetOrderId);
            }
            updateOrderDetails();
        } else {
            const updateResources = () => {
                const resourceType = form.elements.resourceType.value;
                const codeField = form.querySelector('[data-resource-code-field]');
                const codeSelect = form.elements.resourceCode;
                codeField.hidden = resourceType === 'ALL';
                codeSelect.required = resourceType !== 'ALL';
                const items = resourceType === 'EQUIPMENT' ? options.equipment
                    : resourceType === 'PERSON' ? options.people : options.groups;
                codeSelect.innerHTML = resourceType === 'ALL' ? '' : items.map(item => {
                    const line = Array.isArray(item.lineCodes) ? item.lineCodes.join(', ') : item.lineCode;
                    return `<option value="${Aps.esc(item.code)}">${Aps.esc(item.code)} ${Aps.esc(item.name || '')}${line ? ` · ${Aps.esc(line)}` : ''}</option>`;
                }).join('');
            };
            form.elements.resourceType.addEventListener('change', updateResources);
            updateResources();
        }

        form.addEventListener('submit', async event => {
            event.preventDefault();
            const payload = {requestType: type, reason: form.elements.reason.value.trim(), requestKey};
            if (isOrder) {
                payload.orderId = Number(form.elements.orderId.value);
                if (type === 'URGENT') payload.urgentLevel = Number(form.elements.urgentLevel.value);
                if (type === 'DUE_CHANGE') payload.requestedDueAt = form.elements.requestedDueAt.value;
                if (type === 'WORKTIME') {
                    payload.orderOperationId = Number(form.elements.orderOperationId.value);
                    payload.setupMinutes = Number(form.elements.setupMinutes.value);
                    payload.unitMinutes = Number(form.elements.unitMinutes.value);
                }
            } else {
                payload.resourceType = form.elements.resourceType.value;
                payload.resourceCode = payload.resourceType === 'ALL'
                    ? null : form.elements.resourceCode.value;
                payload.startAt = form.elements.startAt.value;
                payload.endAt = form.elements.endAt.value;
            }
            const submit = content.querySelector('button[type="submit"]');
            Aps.clearFormErrors(content);
            Aps.setBusy(submit, true, '提交中…');
            try {
                await Aps.api('/api/workflow/requests', {
                    method: 'POST', body: JSON.stringify(payload)
                });
                Aps.closeModal();
                Aps.toast('申请已提交，等待有专项审批权限的账号处理', 'ok');
                await load();
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(submit, false);
            }
        });
    }

    async function loadUrgentImpact(content, orderId, urgentLevel) {
        if (!orderId) {
            Aps.toast('请先选择订单', 'warn');
            return;
        }
        const button = content.querySelector('button[data-impact]');
        const result = content.querySelector('[data-impact-result]');
        Aps.clearFormErrors(content);
        Aps.setBusy(button, true, '试排中…');
        result.textContent = '正在按当前订单、设备、人员和日历重新排产…';
        try {
            const data = await Aps.api('/api/workflow/requests/urgent-impact', {
                method: 'POST',
                body: JSON.stringify({orderId, urgentLevel})
            });
            result.innerHTML = urgentImpactHtml(data);
        } catch (error) {
            result.textContent = error.message;
        } finally {
            Aps.setBusy(button, false);
        }
    }

    function urgentImpactHtml(data) {
        const comparison = data.comparison || {};
        const impacts = (comparison.impacts || []).slice(0, 6);
        const policy = {
            DUE_DATE: '交期优先',
            URGENT_APPROVED: '已审批急单优先',
            CUSTOMER_LEVEL: '客户等级优先',
            COMBINED: '组合策略'
        }[data.priorityPolicy] || data.priorityPolicy;
        const policyNote = data.urgentLevelApplied
            ? `当前策略：${Aps.esc(policy)}。急单级别参与排序。`
            : `当前策略：${Aps.esc(policy)}。急单级别不参与默认交期排序，因此仅批准级别不会自动提前排产；`
                + '如确需急单优先，应由管理员调整优先级策略后重新试排。';
        const rows = impacts.map(item => {
            const delta = item.deltaMinutes == null ? '—'
                : `${item.deltaMinutes > 0 ? '+' : ''}${item.deltaMinutes} 分钟`;
            return `<tr><td>${Aps.esc(item.orderKey)}</td>
                <td>${Aps.fmtDateTime(item.beforeCompletionAt)}</td>
                <td>${Aps.fmtDateTime(item.afterCompletionAt)}</td>
                <td>${delta}</td>
                <td>${item.beforeLateMinutes || 0} → ${item.afterLateMinutes || 0} 分钟</td></tr>`;
        }).join('');
        return `<div class="${data.urgentLevelApplied ? '' : 'notice'}">${policyNote}</div>
            <div class="cell-sub" style="margin:8px 0">任务开始变动 ${comparison.startChanges || 0} 项 ·
                设备变动 ${comparison.machineChanges || 0} 项 ·
                完工/延期变化订单 ${(comparison.impacts || []).length} 单；
                准时订单 ${data.beforeOnTime} → ${data.afterOnTime}，延期订单 ${data.beforeLate} → ${data.afterLate}。</div>
            ${rows ? `<div class="table-wrap"><table class="data-table">
                <thead><tr><th>订单</th><th>原完工</th><th>试排完工</th><th>变化</th><th>延期分钟</th></tr></thead>
                <tbody>${rows}</tbody></table></div>` : '<div class="empty">没有达到展示阈值的完工或延期变化</div>'}`;
    }

    function orderFormHtml(type) {
        return `
            <label class="form-field"><span>搜索订单</span>
                <div class="input-with-button"><input class="input" name="keyword" maxlength="128"
                    placeholder="生产编号 / 客户订单号 / 产品名称">
                    <button class="btn" type="button" data-search>搜索</button></div></label>
            <label class="form-field"><span>订单 *</span>
                <select class="select" name="orderId" required></select></label>
            <div class="form-field full"><span>订单当前信息</span><div class="form-static" data-order-meta></div></div>
            ${type === 'WORKTIME' ? `
                <label class="form-field full"><span>调整工序 *</span>
                    <select class="select" name="orderOperationId" required></select></label>
                <label class="form-field"><span>新准备工时（分钟）*</span>
                    <input class="input" name="setupMinutes" type="number" min="0" max="1000000" step="0.01" required></label>
                <label class="form-field"><span>新单件工时（分钟）*</span>
                    <input class="input" name="unitMinutes" type="number" min="0" max="1000000" step="0.01" required></label>` : ''}
            ${type === 'URGENT' ? `
                <label class="form-field"><span>申请后的急单级别 *</span>
                    <input class="input" name="urgentLevel" type="number" min="1" max="10" value="1" required></label>
                <div class="form-field full"><span>急单影响试排</span>
                    <button class="btn" type="button" data-impact>试排当前订单的插入影响</button>
                    <div class="form-static" data-impact-result style="margin-top:8px">
                        只比较当前数据下的排产结果，不保存急单级别或计划版本。
                    </div></div>` : ''}
            ${type === 'DUE_CHANGE' ? `
                <label class="form-field"><span>新客户承诺交期 *</span>
                    <input class="input" name="requestedDueAt" type="datetime-local" required></label>
                <div class="form-field"><span>内部截止口径</span>
                    <div class="form-static">批准时按该订单发货缓冲自动重算内部完工截止。</div></div>` : ''}`;
    }

    function overtimeFormHtml(options) {
        return `
            <label class="form-field"><span>加班资源类型 *</span>
                <select class="select" name="resourceType">
                    ${options.allResourceAllowed ? '<option value="ALL">全厂（所有设备和人员）</option>' : ''}
                    <option value="EQUIPMENT">指定设备</option>
                    <option value="PERSON">指定人员</option>
                    <option value="GROUP">指定班组（展开为班组人员）</option>
                </select></label>
            <label class="form-field" data-resource-code-field><span>资源 *</span>
                <select class="select" name="resourceCode"></select></label>
            <label class="form-field"><span>开始时间 *</span>
                <input class="input" name="startAt" type="datetime-local" required></label>
            <label class="form-field"><span>结束时间 *</span>
                <input class="input" name="endAt" type="datetime-local" required></label>`;
    }

    function orderOptionsHtml(orders) {
        if (!orders.length) return '<option value="">没有可选择的未完成订单</option>';
        return orders.map(order => `<option value="${order.id}">${Aps.esc(order.productionNo)} · ${Aps.esc(order.customerOrderNo || '')} · ${Aps.esc(order.productName || '')}</option>`).join('');
    }

    function actionLabel(action) {
        return {SUBMIT: '提交申请', APPROVE: '批准', REJECT: '驳回', CANCEL: '取消'}[action] || action;
    }

    function formatFlatObject(object) {
        return Object.entries(object || {}).map(([key, value]) =>
            `${FIELD_LABELS[key] || key}：${formatField(key, value)}`).join('；');
    }

    function formatField(key, value) {
        if (value === null || value === undefined || value === '') return '—';
        if (/(At|createdAt|decidedAt)$/.test(key)) return Aps.fmtDateTime(value);
        if (key.endsWith('Minutes')) return `${value} 分钟`;
        if (key === 'resourceType') return RESOURCE_TYPES[value] || value;
        if (typeof value === 'object') return JSON.stringify(value);
        return String(value);
    }
})();
