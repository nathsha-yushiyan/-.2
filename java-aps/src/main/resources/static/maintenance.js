(() => {
    'use strict';

    const DUE_STATE = {
        OVERDUE: ['已逾期', 'red'],
        DUE_URGENT: ['紧急到期', 'amber'],
        DUE_SOON: ['即将到期', 'blue'],
        SCHEDULED: ['已安排', 'green'],
        INACTIVE: ['已停用', 'gray']
    };
    const state = {plans: [], equipment: [], meta: null, equipmentReady: false};
    const el = {};

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        ['filterForm', 'filterEquipment', 'filterKeyword', 'filterInactive', 'resetBtn',
            'refreshBtn', 'createBtn', 'maintenanceStats', 'planRows', 'resultSummary']
            .forEach(id => el[id] = document.getElementById(id));
        el.filterForm.addEventListener('submit', event => {
            event.preventDefault();
            loadPlans();
        });
        el.resetBtn.addEventListener('click', () => {
            el.filterEquipment.value = '';
            el.filterKeyword.value = '';
            el.filterInactive.checked = false;
            loadPlans();
        });
        el.refreshBtn.addEventListener('click', loadPlans);
        el.createBtn.addEventListener('click', () => openEditDialog(null));
        el.planRows.addEventListener('click', event => {
            const button = event.target.closest('button[data-action]');
            if (!button) return;
            const plan = state.plans.find(item => item.id === Number(button.dataset.id));
            if (!plan) return;
            const action = button.dataset.action;
            if (action === 'edit') openEditDialog(plan);
            if (action === 'complete') openCompleteDialog(plan);
            if (action === 'activate' || action === 'deactivate') toggleActive(plan, action);
        });

        const user = await Aps.whenUserReady();
        if (!user) return;
        await Promise.all([loadMeta(), loadEquipment()]);
        await loadPlans();
    }

    async function loadMeta() {
        try {
            state.meta = await Aps.api('/api/maintenance/meta');
            el.createBtn.hidden = !state.meta.editAllowed;
        } catch (error) {
            Aps.toast(error.message, 'warn');
        }
    }

    async function loadEquipment() {
        try {
            state.equipment = await Aps.api('/api/maintenance/equipment');
            el.filterEquipment.innerHTML = '<option value="">全部可访问设备</option>' + state.equipment.map(item =>
                `<option value="${Aps.esc(item.code)}">${Aps.esc(item.name || item.code)} · ${Aps.esc(item.code)}${item.active ? '' : '（停用）'}</option>`).join('');
            state.equipmentReady = true;
        } catch (error) {
            Aps.toast(error.message, 'warn');
        }
    }

    async function loadPlans() {
        const params = new URLSearchParams();
        if (el.filterInactive.checked) params.set('includeInactive', 'true');
        if (el.filterEquipment.value) params.set('equipmentCode', el.filterEquipment.value);
        const keyword = el.filterKeyword.value.trim();
        if (keyword) params.set('keyword', keyword);
        el.refreshBtn.disabled = true;
        try {
            state.plans = await Aps.api(`/api/maintenance/plans?${params}`);
            render();
        } catch (error) {
            el.planRows.innerHTML = `<tr><td colspan="9" class="empty">${Aps.esc(error.message)}</td></tr>`;
            el.resultSummary.textContent = '读取失败';
            Aps.toast(error.message, 'warn');
        } finally {
            el.refreshBtn.disabled = false;
        }
    }

    function render() {
        const plans = state.plans;
        const active = plans.filter(plan => plan.active).length;
        const overdue = plans.filter(plan => plan.dueState === 'OVERDUE').length;
        const urgent = plans.filter(plan => plan.dueState === 'DUE_URGENT').length;
        const soon = plans.filter(plan => plan.dueState === 'DUE_SOON').length;
        const stats = [
            ['筛选结果', plans.length, `启用 ${active} · 停用 ${plans.length - active}`],
            ['已逾期', overdue, '下次保养时间已过'],
            ['紧急到期', urgent, `${state.meta?.urgentDays || 3} 天内到期`],
            ['即将到期', soon, `${state.meta?.warningDays || 7} 天内到期`]
        ];
        el.maintenanceStats.innerHTML = stats.map(([label, value, foot]) =>
            `<article class="card ops-stat"><div class="label">${Aps.esc(label)}</div>
             <div class="value">${Aps.fmtNumber(value)}</div><div class="foot">${Aps.esc(foot)}</div></article>`).join('');
        el.resultSummary.textContent = `共 ${plans.length} 个计划；紧急 ${state.meta?.urgentDays ?? '—'} 天、预警 ${state.meta?.warningDays ?? '—'} 天；服务器时间 ${Aps.fmtDateTime(state.meta?.serverTime)}`;

        if (!plans.length) {
            el.planRows.innerHTML = '<tr><td colspan="9" class="empty">当前筛选条件下没有可访问的保养计划。</td></tr>';
            return;
        }
        const canEdit = Boolean(state.meta?.editAllowed);
        el.planRows.innerHTML = plans.map(plan => {
            const due = DUE_STATE[plan.dueState] || [plan.dueState || '未知', 'gray'];
            const days = plan.active && plan.daysUntilDue != null
                ? (plan.daysUntilDue < 0 ? `已超 ${Math.abs(plan.daysUntilDue)} 天` : `剩余 ${plan.daysUntilDue} 天`)
                : '—';
            let actions = '<span class="ops-sub">仅查看</span>';
            if (canEdit) {
                actions = `<div class="ops-actions">
                    <button class="btn small" type="button" data-action="edit" data-id="${plan.id}">编辑</button>
                    ${plan.active ? `<button class="btn small primary" type="button" data-action="complete" data-id="${plan.id}">登记完成</button>` : ''}
                    <button class="btn small" type="button" data-action="${plan.active ? 'deactivate' : 'activate'}" data-id="${plan.id}">${plan.active ? '停用' : '启用'}</button>
                </div>`;
            }
            return `<tr>
                <td><b>${Aps.esc(plan.equipmentName || plan.equipmentCode)}</b>
                    <div class="ops-sub">${Aps.esc(plan.equipmentCode)}</div>
                    <div class="ops-sub">${Aps.esc(plan.equipmentGroup || '')}</div></td>
                <td>${Aps.esc(plan.title)}</td>
                <td>每 ${plan.cycleMonths} 个月<div class="ops-sub">每月 ${plan.dayOfMonth} 日</div></td>
                <td>${plan.durationMinutes} 分钟</td>
                <td>${Aps.fmtDateTime(plan.nextDueAt)}<div class="ops-sub">${days}</div></td>
                <td>${Aps.fmtDateTime(plan.lastDoneAt)}</td>
                <td>${Aps.pill(due[0], due[1])}</td>
                <td>${Aps.pill(plan.active ? '启用' : '停用', plan.active ? 'green' : 'gray')}</td>
                <td>${actions}</td>
            </tr>`;
        }).join('');
    }

    function openEditDialog(plan) {
        if (!state.meta?.editAllowed) return;
        const equipmentOptions = state.equipment.map(item =>
            `<option value="${Aps.esc(item.code)}" ${plan && plan.equipmentCode === item.code ? 'selected' : ''}>${Aps.esc(item.name || item.code)} · ${Aps.esc(item.code)}</option>`).join('');
        const content = Aps.openModal(plan ? '编辑保养计划' : '新增保养计划', `
            <form id="planForm"><div class="form-grid">
                <label class="form-field full"><span>设备 *</span><select class="select" name="equipmentCode" required ${plan ? 'disabled' : ''}>
                    <option value="">请选择设备</option>${equipmentOptions}</select>
                    ${plan ? '<span class="field-hint">编辑时保持原设备；如需更换设备，请新建计划并停用旧计划。</span>' : ''}</label>
                <label class="form-field full"><span>保养项目 *</span><input class="input" name="title" maxlength="128" required value="${Aps.esc(plan?.title || '')}" placeholder="例如：主轴润滑与精度检查"></label>
                <label class="form-field"><span>周期（月）*</span><input class="input" type="number" name="cycleMonths" min="1" value="${plan?.cycleMonths || 1}" required></label>
                <label class="form-field"><span>每月执行日 *</span><input class="input" type="number" name="dayOfMonth" min="1" max="31" value="${plan?.dayOfMonth || 1}" required></label>
                <label class="form-field"><span>预计时长（分钟）*</span><input class="input" type="number" name="durationMinutes" min="1" value="${plan?.durationMinutes || 120}" required></label>
                <label class="form-field"><span>下次保养时间</span><input class="input" type="datetime-local" name="nextDueAt" value="${Aps.toDateTimeInput(plan?.nextDueAt || '')}"></label>
                <label class="form-field"><span>最近完成时间</span><input class="input" type="datetime-local" name="lastDoneAt" value="${Aps.toDateTimeInput(plan?.lastDoneAt || '')}"></label>
                <label class="ops-check-field"><input type="checkbox" name="active" ${!plan || plan.active ? 'checked' : ''}>计划启用</label>
                <div class="form-error full" data-form-error hidden></div>
            </div></form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="planForm">${plan ? '保存修改' : '创建计划'}</button>`);

        const form = content.querySelector('#planForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '保存中…');
            const payload = {
                equipmentCode: plan ? plan.equipmentCode : form.elements.equipmentCode.value,
                title: form.elements.title.value.trim(),
                cycleMonths: Number(form.elements.cycleMonths.value),
                dayOfMonth: Number(form.elements.dayOfMonth.value),
                durationMinutes: Number(form.elements.durationMinutes.value),
                nextDueAt: form.elements.nextDueAt.value || null,
                lastDoneAt: form.elements.lastDoneAt.value || null,
                active: form.elements.active.checked
            };
            try {
                await Aps.api(plan ? `/api/maintenance/plans/${plan.id}` : '/api/maintenance/plans', {
                    method: plan ? 'PUT' : 'POST', body: JSON.stringify(payload)
                });
                Aps.closeModal();
                Aps.toast(plan ? '保养计划已更新' : '保养计划已创建', 'success');
                await loadPlans();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    function openCompleteDialog(plan) {
        const content = Aps.openModal(`登记保养完成 · ${plan.equipmentCode}`, `
            <form id="completeForm"><div class="form-grid">
                <label class="form-field full"><span>实际完成时间</span><input class="input" type="datetime-local" name="completedAt">
                    <span class="field-hint">留空使用服务器当前时间；提交后按周期计算下次保养时间。</span></label>
                <label class="form-field full"><span>完成备注（最多 512 字）</span><textarea class="input" name="note" rows="3" maxlength="512" placeholder="保养内容、发现问题或后续处理"></textarea></label>
                <div class="form-error full" data-form-error hidden></div>
            </div></form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="completeForm">确认已完成</button>`);
        const form = content.querySelector('#completeForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '提交中…');
            try {
                await Aps.api(`/api/maintenance/plans/${plan.id}/complete`, {
                    method: 'POST',
                    body: JSON.stringify({
                        completedAt: form.elements.completedAt.value || null,
                        note: form.elements.note.value.trim() || null
                    })
                });
                Aps.closeModal();
                Aps.toast('保养完成记录已登记', 'success');
                await loadPlans();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    async function toggleActive(plan, action) {
        const button = el.planRows.querySelector(`button[data-action="${action}"][data-id="${plan.id}"]`);
        Aps.setBusy(button, true, '处理中…');
        try {
            await Aps.api(`/api/maintenance/plans/${plan.id}/${action}`, {method: 'POST'});
            Aps.toast(action === 'activate' ? '计划已启用' : '计划已停用', 'success');
            await loadPlans();
        } catch (error) {
            Aps.toast(error.message, 'warn');
            Aps.setBusy(button, false);
        }
    }
})();
