(() => {
    'use strict';

    const {esc} = Aps;
    const MAX_CHANGES = 20;
    const TYPES = {
        DUE_DATE: '订单交期（客户承诺时间）',
        URGENT: '急单级别假设',
        WORKTIME: '订单工序工时假设',
        EQUIPMENT_DOWN: '设备停机',
        PERSON_LEAVE: '人员请假 / 不可用',
        EQUIPMENT_OVERTIME: '设备临时加班',
        PERSON_OVERTIME: '人员临时加班'
    };
    const ORDER_TYPES = new Set(['DUE_DATE', 'URGENT', 'WORKTIME']);
    const RESOURCE_TYPES = new Set([
        'EQUIPMENT_DOWN', 'PERSON_LEAVE', 'EQUIPMENT_OVERTIME', 'PERSON_OVERTIME'
    ]);
    const NUMERIC_FIELDS = new Set([
        'orderId', 'orderOperationId', 'urgentLevel', 'setupMinutes', 'unitMinutes'
    ]);
    const POLICIES = {
        DUE_DATE: '交期优先',
        CUSTOMER_LEVEL: '客户等级优先',
        URGENT_APPROVED: '急单级别优先',
        COMBINED: '订单类型 → 客户等级 → 交期'
    };

    let options = null;
    let rowSequence = 0;
    let rows = [];
    let config = {};

    function dateInput(value) {
        if (!value) return '';
        const date = value instanceof Date ? value : new Date(value);
        return Number.isNaN(date.getTime()) ? '' : Aps.toDateTimeInput(date);
    }

    function selected(value, current) {
        return String(value) === String(current) ? ' selected' : '';
    }

    function orderById(id) {
        return options.orders.find(order => String(order.id) === String(id));
    }

    function resourceKind(type) {
        return type.startsWith('EQUIPMENT_') ? 'equipment' : 'people';
    }

    function createRow(type = 'DUE_DATE') {
        const order = options.orders[0] || null;
        const kind = resourceKind(type);
        const resources = options[kind] || [];
        const now = options.now ? new Date(options.now) : new Date();
        return {
            key: ++rowSequence,
            type,
            orderId: order?.id ?? null,
            orderOperationId: order?.operations?.[0]?.id ?? null,
            urgentLevel: null,
            setupMinutes: null,
            unitMinutes: null,
            dueAt: dateInput(order?.dueAt),
            resourceCode: resources[0]?.code || '',
            startAt: dateInput(new Date(now.getTime() + 60 * 60 * 1000)),
            endAt: dateInput(new Date(now.getTime() + 5 * 60 * 60 * 1000))
        };
    }

    function syncRow(row, rowElement) {
        if (!rowElement) return;
        const controls = [...rowElement.querySelectorAll('[data-field]')];
        if (rowElement.matches?.('[data-field]')) controls.push(rowElement);
        controls.forEach(input => {
            const field = input.dataset.field;
            const raw = input.value;
            if (NUMERIC_FIELDS.has(field)) {
                row[field] = raw === '' ? null : Number(raw);
            } else {
                row[field] = raw || null;
            }
        });
    }

    function syncAll(content) {
        content.querySelectorAll('[data-row-key]').forEach(rowElement => {
            const row = rows.find(item => String(item.key) === rowElement.dataset.rowKey);
            if (row) syncRow(row, rowElement);
        });
    }

    function orderSelect(row) {
        if (!options.orders.length) {
            return '<select class="select" data-field="orderId" required><option value="">当前没有可排产订单</option></select>';
        }
        return `<select class="select" data-field="orderId" required>
            <option value="">请选择订单</option>
            ${options.orders.map(order => `<option value="${order.id}"${selected(order.id, row.orderId)}>${esc(order.orderKey)} · ${esc(order.productName || '未命名产品')} · ${esc(order.lineCode || '未分线')}</option>`).join('')}
        </select>`;
    }

    function operationSelect(row, order) {
        const operations = order?.operations || [];
        if (!order) return '<select class="select" data-field="orderOperationId" required><option value="">请先选择订单</option></select>';
        if (!operations.length) return '<select class="select" data-field="orderOperationId" required><option value="">该订单没有可排产工序</option></select>';
        return `<select class="select" data-field="orderOperationId" required>
            ${operations.map(operation => `<option value="${operation.id}"${selected(operation.id, row.orderOperationId)}>${operation.seq}. ${esc(operation.name || operation.group || '工序')}${operation.group ? ` · ${esc(operation.group)}` : ''}</option>`).join('')}
        </select>`;
    }

    function resourceSelect(row) {
        const kind = resourceKind(row.type);
        const resources = options[kind] || [];
        return `<select class="select" data-field="resourceCode" required>
            <option value="">请选择资源</option>
            ${resources.map(resource => `<option value="${esc(resource.code)}"${selected(resource.code, row.resourceCode)}>${esc(resource.name)} · ${esc(resource.code)}${resource.group ? ` · ${esc(resource.group)}` : ''}</option>`).join('')}
        </select>`;
    }

    function field(label, control, hint = '', full = false) {
        return `<label class="form-field${full ? ' full' : ''}">
            <span class="form-label">${esc(label)}</span>
            ${control}
            ${hint ? `<span class="field-hint">${esc(hint)}</span>` : ''}
        </label>`;
    }

    function rowHtml(row, index) {
        const order = orderById(row.orderId);
        let detail = '';
        if (row.type === 'DUE_DATE') {
            const buffer = order?.dueAt && order?.internalDueAt
                ? Math.max(0, Math.round((new Date(order.dueAt) - new Date(order.internalDueAt)) / 60000))
                : 0;
            detail = `${field('调整订单', orderSelect(row))}
                ${field('新的客户承诺交期', `<input class="input" type="datetime-local" data-field="dueAt" value="${esc(row.dueAt || '')}" required step="60">`,
                    `当前 ${Aps.fmtDateTime(order?.dueAt)}；内部截止会按当前发货缓冲 ${buffer} 分钟同步重算。`)}`;
        } else if (row.type === 'URGENT') {
            detail = `${field('调整订单', orderSelect(row))}
                ${field('假设急单级别', `<input class="input" type="number" data-field="urgentLevel" min="1" max="10" step="1" value="${esc(row.urgentLevel ?? '')}" required placeholder="1—10">`,
                    `当前级别 ${order?.urgentLevel ?? '—'}；是否影响排序取决于当前优先级策略。`)}`;
        } else if (row.type === 'WORKTIME') {
            const operation = order?.operations?.find(item => String(item.id) === String(row.orderOperationId));
            detail = `${field('调整订单', orderSelect(row))}
                ${field('订单工序', operationSelect(row, order))}
                ${field('新准备工时（分钟）', `<input class="input" type="number" data-field="setupMinutes" min="0" max="1000000" step="0.1" value="${esc(row.setupMinutes ?? '')}" placeholder="留空表示不变">`,
                    `当前 ${operation?.setupMinutes ?? '—'} 分钟。`)}
                ${field('新单件工时（分钟/件）', `<input class="input" type="number" data-field="unitMinutes" min="0" max="1000000" step="0.1" value="${esc(row.unitMinutes ?? '')}" placeholder="留空表示不变">`,
                    `当前 ${operation?.unitMinutes ?? '—'} 分钟；至少填写一项。同一订单工序的全部生产批次都会使用该假设。`)}`;
        } else {
            const isPerson = row.type.startsWith('PERSON_');
            detail = `${field(isPerson ? '选择人员' : '选择设备', resourceSelect(row))}
                <div class="scenario-time-pair">
                    ${field('开始时间', `<input class="input" type="datetime-local" data-field="startAt" value="${esc(row.startAt || '')}" required step="60">`)}
                    ${field('结束时间', `<input class="input" type="datetime-local" data-field="endAt" value="${esc(row.endAt || '')}" required step="60">`)}
                </div>
                <div class="form-hint full">${row.type.includes('OVERTIME')
                    ? '该区间会作为临时可用加班窗口加入试排，只影响本次计算，不会生成已批准加班申请。'
                    : '该区间会封锁对应设备或人员的可用时间；已有停机、请假和前序延误仍会参与计算。'}</div>`;
        }
        return `<section class="scenario-row" data-row-key="${row.key}">
            <div class="scenario-row-head">
                <span class="scenario-row-index">调整 ${index + 1}</span>
                <select class="select" data-field="type" aria-label="调整类型">
                    ${Object.entries(TYPES).map(([value, label]) => `<option value="${value}"${selected(value, row.type)}>${esc(label)}</option>`).join('')}
                </select>
                <button class="btn small danger" type="button" data-remove-row="${row.key}">移除</button>
            </div>
            <div class="scenario-fields">${detail}</div>
        </section>`;
    }

    function parentOptions() {
        const runs = config.parentOptions || [];
        if (!runs.length) return '';
        return `<label class="form-field full scenario-parent">
            <span class="form-label">连续性 / 比较基准版本</span>
            <select class="select" id="scenarioParentRun">
                <option value="">系统默认（优先基线，其次当前发布版本）</option>
                ${runs.map(run => `<option value="${run.id}"${selected(run.id, config.selectedParentRunId)}>#${run.id} · ${esc(Aps.fmtDateTime(run.createdAt))} · ${esc(run.status || '')}</option>`).join('')}
            </select>
            <span class="field-hint">默认使用当前查看版本的固定任务作为上一版锚点；已开工、人工锁定及冻结任务不能通过试排绕过保护。</span>
        </label>`;
    }

    function bindClose(content) {
        content.querySelectorAll('[data-modal-close]').forEach(button =>
            button.addEventListener('click', Aps.closeModal));
    }

    function renderForm(nextConfig = config) {
        config = nextConfig;
        const content = Aps.openModal('自动排产试算', `
            <form id="scenarioForm">
                <div class="scenario-notice">
                    <strong>只试算，不改正式计划。</strong>
                    这里的交期、急单、工时和资源区间都是临时假设；不会保存到订单、工序、申请或日历，也不会创建排产版本，更不能直接发布。
                </div>
                <div class="scenario-policy">
                    <span>优先级：${esc(POLICIES[options.priorityPolicy] || options.priorityPolicy || '—')}</span>
                    <span>冻结窗口：${options.freezeDays ?? 0} 天</span>
                    <span>展望：${options.horizonDays ?? '—'} 天</span>
                </div>
                <div class="form-grid">${parentOptions()}</div>
                <div class="scenario-list" id="scenarioChanges">
                    ${rows.map((row, index) => rowHtml(row, index)).join('')}
                </div>
                <div class="scenario-add-row">
                    <button class="btn small" id="addScenarioChange" type="button" ${rows.length >= MAX_CHANGES ? 'disabled' : ''}>＋ 添加一项调整</button>
                    <span class="field-hint">每次最多 ${MAX_CHANGES} 项；工时假设作用于同一订单工序的全部批次。</span>
                </div>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" id="scenarioSubmit" type="submit" form="scenarioForm">开始试算并查看影响</button>`);
        content.closest('dialog')?.classList.add('scenario-dialog');
        bindClose(content);

        const form = content.querySelector('#scenarioForm');
        const parentRun = content.querySelector('#scenarioParentRun');
        parentRun?.addEventListener('change', () => {
            config.selectedParentRunId = parentRun.value ? Number(parentRun.value) : null;
        });
        const list = content.querySelector('#scenarioChanges');
        list.addEventListener('input', event => {
            if (event.target.matches('select')) return;
            const element = event.target.closest('[data-row-key]');
            const row = rows.find(item => String(item.key) === element?.dataset.rowKey);
            syncRow(row, element);
        });
        list.addEventListener('change', event => {
            const element = event.target.closest('[data-row-key]');
            const row = rows.find(item => String(item.key) === element?.dataset.rowKey);
            if (!row) return;
            const fieldName = event.target.dataset.field;
            syncRow(row, element);
            if (fieldName === 'type') {
                if (RESOURCE_TYPES.has(row.type)) {
                    const resources = options[resourceKind(row.type)] || [];
                    if (!resources.some(resource => resource.code === row.resourceCode)) {
                        row.resourceCode = resources[0]?.code || '';
                    }
                } else if (!ORDER_TYPES.has(row.type)) {
                    row.type = 'DUE_DATE';
                }
            }
            if (fieldName === 'orderId') {
                const order = orderById(row.orderId);
                row.orderOperationId = order?.operations?.[0]?.id ?? null;
                if (row.type === 'DUE_DATE' && order?.dueAt) row.dueAt = dateInput(order.dueAt);
            }
            if (fieldName === 'type' || fieldName === 'orderId') renderForm(config);
        });
        list.addEventListener('click', event => {
            const button = event.target.closest('[data-remove-row]');
            if (!button) return;
            syncAll(content);
            rows = rows.filter(row => String(row.key) !== button.dataset.removeRow);
            if (!rows.length) rows.push(createRow(options.orders.length ? 'DUE_DATE' : 'EQUIPMENT_DOWN'));
            renderForm(config);
        });
        content.querySelector('#addScenarioChange').addEventListener('click', () => {
            if (rows.length >= MAX_CHANGES) return;
            syncAll(content);
            rows.push(createRow(options.orders.length ? 'DUE_DATE' : 'EQUIPMENT_DOWN'));
            renderForm(config);
        });

        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            syncAll(content);
            if (!form.reportValidity()) return;
            for (const row of rows) {
                if (row.type === 'WORKTIME' && row.setupMinutes == null && row.unitMinutes == null) {
                    Aps.showFormError(content, new Error('每项工时假设至少填写新准备工时或新单件工时之一；留空项保持原值。'));
                    return;
                }
                if (RESOURCE_TYPES.has(row.type) && (!row.startAt || !row.endAt || row.endAt <= row.startAt)) {
                    Aps.showFormError(content, new Error('资源不可用或加班区间的结束时间必须晚于开始时间。'));
                    return;
                }
            }
            const submit = content.querySelector('#scenarioSubmit');
            Aps.setBusy(submit, true, '正在内存试排…');
            try {
                const parentRunValue = content.querySelector('#scenarioParentRun')?.value;
                const parentRunId = parentRunValue ? Number(parentRunValue) : null;
                config.selectedParentRunId = parentRunId;
                const result = await Aps.api('/api/schedule/scenario', {
                    method: 'POST',
                    body: JSON.stringify({
                        parentRunId,
                        changes: rows.map(toRequest)
                    })
                });
                renderResult(result);
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(submit, false);
            }
        });
    }

    function toRequest(row) {
        const request = {type: row.type};
        if (ORDER_TYPES.has(row.type)) request.orderId = row.orderId;
        if (row.type === 'DUE_DATE') request.dueAt = row.dueAt;
        if (row.type === 'URGENT') request.urgentLevel = row.urgentLevel;
        if (row.type === 'WORKTIME') {
            request.orderOperationId = row.orderOperationId;
            if (row.setupMinutes != null) request.setupMinutes = row.setupMinutes;
            if (row.unitMinutes != null) request.unitMinutes = row.unitMinutes;
        }
        if (RESOURCE_TYPES.has(row.type)) {
            request.resourceCode = row.resourceCode;
            request.startAt = row.startAt;
            request.endAt = row.endAt;
        }
        return request;
    }

    function metricRow(label, before, after, formatter = value => value ?? '—', tone = '') {
        const numericBefore = Number(before);
        const numericAfter = Number(after);
        const delta = Number.isFinite(numericBefore) && Number.isFinite(numericAfter)
            ? numericAfter - numericBefore : null;
        const deltaClass = tone === 'late'
            ? (delta > 0 ? 'text-red' : delta < 0 ? 'text-green' : '')
            : tone === 'positive'
                ? (delta > 0 ? 'text-green' : delta < 0 ? 'text-red' : '')
                : '';
        return `<tr>
            <td>${esc(label)}</td>
            <td>${esc(formatter(before))}</td>
            <td class="scenario-after-value">${esc(formatter(after))}</td>
            <td class="${deltaClass}">${delta == null ? '—' : `${delta > 0 ? '+' : ''}${delta}`}</td>
        </tr>`;
    }

    function renderResult(result) {
        const before = result.before || {};
        const after = result.after || {};
        const comparison = result.comparison || {};
        const lateOrders = result.lateOrders || [];
        const warnings = result.warnings || [];
        const applied = result.appliedChanges || [];
        const content = Aps.openModal('自动试算结果 · 未保存', `
            <div class="scenario-result">
                <div class="scenario-notice success">
                    <strong>本次仅为内存试排，未修改任何正式业务数据，也未创建版本。</strong>
                    ${result.parentRunId ? `连续性基准为版本 #${result.parentRunId}；` : ''}试排结果不能直接发布。若要落地，请先通过正式申请/审批或业务页面保存变更，再读取已生效数据生成普通草稿。
                </div>
                ${warnings.length ? `<div class="scenario-warnings"><b>试排提示</b><ul>${warnings.map(warning => `<li>${esc(warning)}</li>`).join('')}</ul></div>` : ''}
                <h3 class="scenario-section-title">本次应用的显式假设（${applied.length}）</h3>
                <div class="table-wrap scenario-table-wrap"><table class="data-table">
                    <thead><tr><th>类型</th><th>订单 / 资源</th><th>规范化说明</th></tr></thead>
                    <tbody>${applied.map(change => `<tr>
                        <td>${esc(TYPES[change.type] || change.type)}</td>
                        <td class="nowrap">${esc(change.orderKey || change.resourceCode || '—')}</td>
                        <td>${esc(change.description || '')}</td>
                    </tr>`).join('')}</tbody>
                </table></div>
                <h3 class="scenario-section-title">排产指标前后对比</h3>
                <div class="table-wrap"><table class="data-table scenario-metrics">
                    <thead><tr><th>指标</th><th>调整前</th><th>试排后</th><th>差值</th></tr></thead>
                    <tbody>
                        ${metricRow('订单总数', before.total, after.total)}
                        ${metricRow('预测准时订单', before.onTime, after.onTime, value => value, 'positive')}
                        ${metricRow('预测延期订单', before.late, after.late, value => value, 'late')}
                        ${metricRow('排产任务数', before.totalTasks, after.totalTasks)}
                        ${metricRow('跨组替代任务', before.altTasks, after.altTasks)}
                        ${metricRow('总排产分钟', before.totalScheduledMinutes, after.totalScheduledMinutes)}
                    </tbody>
                </table></div>
                <h3 class="scenario-section-title">任务与订单影响</h3>
                ${ScheduleUi.comparisonSummary(comparison)}
                <h3 class="scenario-section-title">试排后全部延期订单（${lateOrders.length}）</h3>
                <div class="table-wrap scenario-table-wrap"><table class="data-table">
                    <thead><tr><th>生产编号</th><th>产品</th><th>客户交期</th><th>预计完工</th><th>延期分钟</th><th>风险</th></tr></thead>
                    <tbody>${lateOrders.length ? lateOrders.map(order => `<tr>
                        <td class="order-number">${esc(order.orderKey)}</td>
                        <td>${esc(order.productName || '')}</td>
                        <td>${Aps.fmtDateTime(order.dueAt)}</td>
                        <td>${Aps.fmtDateTime(order.completionAt)}</td>
                        <td class="num text-red">${order.lateMinutes ?? 0}</td>
                        <td>${esc(order.risk || '—')}</td>
                    </tr>`).join('') : '<tr><td colspan="6" class="empty">试排后没有延期订单</td></tr>'}</tbody>
                </table></div>
                <div class="scenario-formal-path">
                    <b>如何正式落地？</b>
                    <div class="scenario-link-row">
                        <a class="btn small" href="/workflow.html">急单 / 交期 / 工时 / 加班申请</a>
                        <a class="btn small" href="/exceptions.html">设备停机 / 人员请假登记</a>
                        <a class="btn small" href="/index.html">核对订单与工序</a>
                    </div>
                    <span>正式变更审批生效后，再生成普通排产草稿、核对版本对比，并按现有提交、审批、签收和发布流程执行；当前假设不会自动带入。</span>
                </div>
            </div>`, `
            <button class="btn" type="button" data-modal-close>关闭</button>
            <button class="btn" id="scenarioBack" type="button">返回修改假设</button>
            <button class="btn primary" id="scenarioFormalPreview" type="button">按已生效数据生成正式草稿</button>`);
        content.closest('dialog')?.classList.add('scenario-dialog');
        bindClose(content);
        content.querySelector('#scenarioBack').addEventListener('click', () => renderForm(config));
        content.querySelector('#scenarioFormalPreview').addEventListener('click', () => {
            Aps.closeModal();
            if (typeof config.onFormalPreview === 'function') config.onFormalPreview();
            else window.location.href = '/gantt.html';
        });
    }

    async function open(nextConfig = {}) {
        if (!Aps.hasPermission('schedule:edit') || Aps.getUser()?.dataScope !== 'ALL') {
            Aps.toast('全厂自动试算仅允许具有排产编辑权限的全厂数据范围账号使用', 'warn');
            return;
        }
        try {
            options = await Aps.api('/api/schedule/scenario/options');
            config = nextConfig;
            rows = [createRow(options.orders.length ? 'DUE_DATE' : 'EQUIPMENT_DOWN')];
            renderForm(config);
        } catch (error) {
            Aps.toast(error.message || '无法读取试算选项', 'warn');
        }
    }

    window.ScheduleScenario = {open};
})();
