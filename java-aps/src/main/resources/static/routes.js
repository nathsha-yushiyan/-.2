(() => {
    'use strict';

    const state = {lines: [], routes: [], equipment: [], lineCode: ''};
    const el = id => document.getElementById(id);
    const canEdit = () => Aps.hasPermission('process:edit');
    const canManageLines = () => Aps.hasPermission('master:edit');

    function lineOptions(route) {
        const lines = [...state.lines];
        if (route.lineCode && !lines.some(line => line.code === route.lineCode)) {
            lines.unshift({code: route.lineCode, name: `${route.lineCode}（当前已停用）`});
        }
        return lines.map(line => `<option value="${Aps.esc(line.code)}" ${line.code === route.lineCode ? 'selected' : ''}>${Aps.esc(line.name || line.shortName || line.code)} · ${Aps.esc(line.code)}</option>`).join('');
    }

    async function load() {
        try {
            const [data, resources] = await Promise.all([
                Aps.api('/api/master/order-form'),
                canEdit() ? Aps.api('/api/master/resources') : Promise.resolve(null)
            ]);
            state.lines = data.lines || [];
            state.routes = data.routes || [];
            state.equipment = resources?.equipment || [];
        } catch (error) {
            Aps.toast(error.message, 'warn');
            el('routeList').innerHTML = `<div class="empty">${Aps.esc(error.message)}</div>`;
            return;
        }
        renderLines();
        renderFilter();
        renderRoutes();
    }

    function renderLines() {
        const count = code => code ? state.routes.filter(route => route.lineCode === code).length : state.routes.length;
        el('lineGrid').innerHTML = [
            {code: '', name: '全部产线', description: '显示所有产品族工艺路线', shortName: 'ALL'}
        ].concat(state.lines).map(line => `<button type="button" class="line-card${state.lineCode === line.code ? ' active' : ''}" data-line-code="${Aps.esc(line.code)}">
            <div class="line-name">${Aps.esc(line.name || line.shortName || line.code || '全部产线')}</div>
            <div class="line-desc">${Aps.esc(line.description || (line.code ? `产线编码 ${line.code}` : '全部工艺模板'))}</div>
            <div class="line-meta"><span>${count(line.code)} 条工艺路线</span><span>${line.code ? Aps.esc(line.code) : 'ALL'}</span></div>
        </button>`).join('');
        el('lineGrid').querySelectorAll('[data-line-code]').forEach(button => {
            button.addEventListener('click', () => {
                state.lineCode = button.dataset.lineCode;
                el('lineFilter').value = state.lineCode;
                renderLines();
                renderRoutes();
            });
        });
    }

    function renderFilter() {
        el('lineFilter').innerHTML = '<option value="">全部产线</option>' + state.lines.map(line =>
            `<option value="${Aps.esc(line.code)}">${Aps.esc(line.name || line.code)}</option>`).join('');
        el('lineFilter').value = state.lineCode;
    }

    function renderRoutes() {
        const routes = state.lineCode ? state.routes.filter(route => route.lineCode === state.lineCode) : state.routes;
        const lineName = code => state.lines.find(line => line.code === code)?.name || code;
        el('routeSummary').textContent = `显示 ${routes.length} 条路线、${routes.reduce((sum, route) => sum + route.operations.length, 0)} 道模板工序`;
        if (!routes.length) {
            el('routeList').innerHTML = '<div class="empty">该产线暂无启用的工艺路线</div>';
            return;
        }
        el('routeList').innerHTML = routes.map(route => `<article class="route-template">
            <div class="route-head">
                <div class="route-head-main"><div class="route-title">${Aps.esc(route.label || route.productName || route.code)}</div>
                    <div class="route-sub">${Aps.esc(route.code)} · ${Aps.esc(lineName(route.lineCode))} · ${Aps.esc(route.productName || '')}</div></div>
                <div class="route-actions">
                    ${canManageLines() ? `<button class="btn small" data-line-route="${Aps.esc(route.code)}" type="button">调整产线</button>` : ''}
                    ${canEdit() ? `<button class="btn small" data-edit-route="${Aps.esc(route.code)}" type="button">${Aps.icon('edit')}编辑工时</button>` : ''}
                </div>
            </div>
            <div class="route-ops">${route.operations.map(op => `<div class="route-op">
                <div class="route-op-name">${op.seq}. ${Aps.esc(op.name)}</div>
                <div class="route-op-time"><span class="route-op-group">${Aps.esc(op.group || '未分组')}</span>
                    ${op.designatedEquipmentCode ? `<span class="route-op-designated">指定机台 ${Aps.esc(op.designatedEquipmentCode)}</span>` : ''}<br>
                    准备 ${op.setupMinutes} 分 · 单件 ${op.unitMinutes} 分</div>
            </div>`).join('')}</div>
        </article>`).join('');
        el('routeList').querySelectorAll('[data-edit-route]').forEach(button => {
            button.addEventListener('click', () => openHoursEditor(button.dataset.editRoute));
        });
        el('routeList').querySelectorAll('[data-line-route]').forEach(button => {
            button.addEventListener('click', () => openLineEditor(button.dataset.lineRoute));
        });
    }

    function openLineEditor(code) {
        const route = state.routes.find(item => item.code === code);
        if (!route) return;
        const content = Aps.openModal(`调整路线产线 · ${route.label || route.productName || route.code}`, `
            <form id="routeLineForm">
                <div class="route-edit-notice">路线产线只决定之后新建订单的默认归属和可选设备范围。此操作不会批量修改已有订单，也不会重写订单工序或已发布计划；已有订单请在订单详情中单独改线。</div>
                <div class="form-field">
                    <label class="form-label" for="routeLineCode">路线所属产线 *</label>
                    <select class="select" id="routeLineCode" name="lineCode" required>${lineOptions(route)}</select>
                </div>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="routeLineForm">保存路线产线</button>`);
        content.querySelectorAll('[data-modal-close]').forEach(button => button.addEventListener('click', Aps.closeModal));
        const form = content.querySelector('#routeLineForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '保存中…');
            try {
                await Aps.api(`/api/master/routes/${encodeURIComponent(code)}/line`, {
                    method: 'PUT',
                    body: JSON.stringify({lineCode: form.elements.lineCode.value})
                });
                Aps.closeModal();
                Aps.toast('路线产线已保存；已有订单未被修改', 'success');
                await load();
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(submit, false);
            }
        });
    }

    function openHoursEditor(code) {
        const route = state.routes.find(item => item.code === code);
        if (!route) return;
        const content = Aps.openModal(`编辑工时 · ${route.label || route.productName || route.code}`, `
            <form id="routeHoursForm">
                <div class="route-edit-notice">只修改工艺模板，不回写已有订单工序快照。指定机台在排产时为硬约束（不可拆分到其他机台）；已有订单如需调整请在订单详情里临时修改。</div>
                <div class="hours-edit-table">
                    <div class="hours-edit-head"><span>序号 / 工序</span><span>设备组</span><span>指定机台（硬约束）</span><span>准备工时（分）</span><span>单件工时（分）</span></div>
                    ${route.operations.map(op => `<div class="hours-edit-row" data-op-row data-seq="${op.seq}">
                        <div><strong>${op.seq}. ${Aps.esc(op.name)}</strong></div>
                        <div class="muted">${Aps.esc(op.group || '—')}</div>
                        <select class="input" name="designated-${op.seq}" aria-label="${Aps.esc(op.name)}指定机台">
                            <option value="">不指定</option>
                            ${state.equipment.map(eq => `<option value="${Aps.esc(eq.code)}"${eq.code === op.designatedEquipmentCode ? ' selected' : ''}>${Aps.esc(eq.code)} · ${Aps.esc(eq.name || '')}</option>`).join('')}
                        </select>
                        <input class="input" type="number" min="0" step="0.1" name="setup-${op.seq}" value="${op.setupMinutes}" aria-label="${Aps.esc(op.name)}准备工时" required>
                        <input class="input" type="number" min="0" step="0.1" name="unit-${op.seq}" value="${op.unitMinutes}" aria-label="${Aps.esc(op.name)}单件工时" required>
                    </div>`).join('')}
                </div>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="routeHoursForm">保存模板工时</button>`);
        content.querySelectorAll('[data-modal-close]').forEach(button => button.addEventListener('click', Aps.closeModal));
        const form = content.querySelector('#routeHoursForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const operations = [...form.querySelectorAll('[data-op-row]')].map(row => ({
                seqNo: Number(row.dataset.seq),
                setupMinutes: Number(form.elements[`setup-${row.dataset.seq}`].value),
                unitMinutes: Number(form.elements[`unit-${row.dataset.seq}`].value),
                designatedEquipmentCode: form.elements[`designated-${row.dataset.seq}`].value
            }));
            if (operations.some(op => !Number.isFinite(op.setupMinutes) || !Number.isFinite(op.unitMinutes)
                    || op.setupMinutes < 0 || op.unitMinutes < 0)) {
                const error = new Error('工时必须是大于或等于 0 的数字');
                Aps.showFormError(content, error);
                return;
            }
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '保存中…');
            try {
                await Aps.api(`/api/master/routes/${encodeURIComponent(code)}/hours`, {
                    method: 'PUT', body: JSON.stringify({operations})
                });
                Aps.closeModal();
                Aps.toast('工艺模板工时已保存；已有订单快照未改变', 'success');
                await load();
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(submit, false);
            }
        });
    }

    el('lineFilter').addEventListener('change', event => {
        state.lineCode = event.target.value;
        renderLines();
        renderRoutes();
    });
    el('refreshRoutesBtn').addEventListener('click', load);
    document.addEventListener('aps:user', renderRoutes);
    Aps.whenUserReady().then(load);
})();
