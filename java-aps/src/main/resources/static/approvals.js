(() => {
    'use strict';

    const FLOW_STATUS = {
        DRAFT: ['草稿', 'gray'],
        PENDING_APPROVAL: ['待审批', 'amber'],
        REJECTED: ['已驳回', 'red'],
        PENDING_SIGN: ['待产线签收', 'blue'],
        READY_TO_PUBLISH: ['待发布', 'green'],
        PUBLISHED: ['已发布', 'green'],
        ARCHIVED: ['已归档', 'gray']
    };
    const NODE_LABEL = {SUBMIT: '提交', APPROVE: '审批', SIGN: '产线签收'};
    const APPROVAL_STATUS = {
        SUBMITTED: ['已提交', 'blue'],
        PENDING: ['待处理', 'amber'],
        APPROVED: ['已批准', 'green'],
        REJECTED: ['已驳回', 'red'],
        SIGNED: ['已签收', 'green']
    };

    const state = {flows: [], approvalEnabled: false};
    const el = {};

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        ['refreshBtn', 'flowRows', 'flowSummary', 'modeNotice'].forEach(id => el[id] = document.getElementById(id));
        el.refreshBtn.addEventListener('click', load);
        const user = await Aps.whenUserReady();
        if (!user) return;
        await load();
    }

    async function load() {
        el.refreshBtn.disabled = true;
        try {
            state.flows = await Aps.api('/api/workflow/plans');
            state.approvalEnabled = state.flows.length ? state.flows[0].approvalEnabled : true;
            render();
        } catch (error) {
            el.flowRows.innerHTML = `<tr><td colspan="7" class="empty">${Aps.esc(error.message)}</td></tr>`;
            el.flowSummary.textContent = '读取失败';
        } finally {
            el.refreshBtn.disabled = false;
        }
    }

    function render() {
        el.modeNotice.hidden = false;
        el.modeNotice.textContent = state.approvalEnabled
            ? '审批流程已启用：提交 → 批准/驳回 → 产线签收 → 发布。'
            : '审批流程当前关闭：有 schedule:publish 权限的账号可直接发布；开启后的新版本才需要完整流转。';
        el.flowSummary.textContent = `最近 ${state.flows.length} 个排产版本；仅显示当前账号可查看的版本`;
        if (!state.flows.length) {
            el.flowRows.innerHTML = '<tr><td colspan="7" class="empty">暂无可查看的排产版本，请先试排</td></tr>';
            return;
        }
        el.flowRows.innerHTML = state.flows.map(flow => {
            const run = flow.run;
            const status = FLOW_STATUS[run.flowStatus] || [run.flowStatus, 'gray'];
            const pending = flow.pendingLineCodes || [];
            const actions = actionButtons(flow);
            const runNumber = Aps.hasPermission('schedule:view')
                ? `<a href="/gantt.html?runId=${run.id}"><b>#${run.id}</b></a>`
                : `<b>#${run.id}</b>`;
            return `<tr>
                <td>${runNumber}
                    <div class="cell-sub">${Aps.esc(run.status || '')} · ${Aps.fmtDateTime(run.createdAt)}</div></td>
                <td>${Aps.pill(status[0], status[1])}</td>
                <td><div>${Aps.fmtDateTime(run.submittedAt)}</div>
                    <div class="cell-sub">批准 ${Aps.fmtDateTime(run.approvedAt)}</div></td>
                <td><div>签收 ${Aps.fmtDateTime(run.signedAt)}</div>
                    <div class="cell-sub">发布 ${Aps.fmtDateTime(run.publishedAt)}</div></td>
                <td>${pending.length ? pending.map(line => `<span class="line-chip">${Aps.esc(line || '未分配产线')}</span>`).join(' ') : '—'}</td>
                <td>${Aps.esc(run.note || '—')}</td>
                <td><div class="row-actions">${actions}</div></td>
            </tr>`;
        }).join('');

        el.flowRows.querySelectorAll('button[data-action]').forEach(button => {
            button.addEventListener('click', () => {
                const flow = state.flows.find(item => item.run.id === Number(button.dataset.runId));
                if (!flow) return;
                const action = button.dataset.action;
                if (action === 'detail') openDetail(flow);
                if (action === 'submit') openDecision(flow, 'submit');
                if (action === 'approve') openDecision(flow, 'approve');
                if (action === 'reject') openDecision(flow, 'reject');
                if (action === 'sign') openSign(flow);
                if (action === 'publish') publish(flow, button);
            });
        });
    }

    function actionButtons(flow) {
        const id = flow.run.id;
        const status = flow.run.flowStatus;
        const runStatus = flow.run.status;
        const buttons = [`<button class="btn small" type="button" data-action="detail" data-run-id="${id}">流转记录</button>`];
        if (Aps.hasPermission('plan:submit') && ['DRAFT', 'REJECTED'].includes(status) && runStatus === 'DRAFT') {
            buttons.unshift(`<button class="btn small primary" type="button" data-action="submit" data-run-id="${id}">提交审批</button>`);
        }
        const canDecide = Aps.hasPermission('plan:approve') || Aps.hasPermission('schedule:publish');
        if (canDecide && status === 'PENDING_APPROVAL') {
            buttons.unshift(`<button class="btn small primary" type="button" data-action="approve" data-run-id="${id}">批准</button>`);
            buttons.unshift(`<button class="btn small danger" type="button" data-action="reject" data-run-id="${id}">驳回</button>`);
        }
        const canSign = Aps.hasPermission('plan:sign') || Aps.hasPermission('schedule:publish');
        if (canSign && status === 'PENDING_SIGN' && flow.pendingLineCodes.length) {
            buttons.unshift(`<button class="btn small primary" type="button" data-action="sign" data-run-id="${id}">产线签收</button>`);
        }
        const canPublish = Aps.hasPermission('schedule:publish');
        if (canPublish && ((state.approvalEnabled && status === 'READY_TO_PUBLISH')
            || (!state.approvalEnabled && runStatus === 'DRAFT'))) {
            buttons.unshift(`<button class="btn small primary" type="button" data-action="publish" data-run-id="${id}">发布</button>`);
        }
        return buttons.join('');
    }

    function openDecision(flow, kind) {
        const isSubmit = kind === 'submit';
        const isReject = kind === 'reject';
        const title = isSubmit ? `提交版本 #${flow.run.id} 审批`
            : isReject ? `驳回版本 #${flow.run.id}` : `批准版本 #${flow.run.id}`;
        const endpoint = `/api/workflow/plans/runs/${flow.run.id}/${kind}`;
        const body = `<form id="decisionForm"><div class="form-grid">
            <label class="form-field full"><span>${isReject ? '驳回原因 *' : '审批意见'}</span>
                <textarea class="input" name="comment" rows="4" maxlength="1024" ${isReject ? 'required' : ''}
                    placeholder="${isReject ? '请说明需要重新调整的内容' : '可填写审批说明，留空也可提交'}"></textarea></label>
            <div class="form-error full" data-form-error hidden></div>
        </div></form>`;
        const footer = `<button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn ${isReject ? 'danger' : 'primary'}" type="submit" form="decisionForm">${title}</button>`;
        const content = Aps.openModal(title, body, footer);
        const form = content.querySelector('#decisionForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            await performDecision(content, form, endpoint, {
                comment: form.elements.comment.value.trim() || null
            });
        });
    }

    function openSign(flow) {
        const options = flow.pendingLineCodes.map(line =>
            `<option value="${Aps.esc(line || '')}">${Aps.esc(line || '未分配产线（仅全厂数据范围可签）')}</option>`).join('');
        const body = `<form id="signForm"><div class="form-grid">
            <label class="form-field full"><span>签收产线</span><select class="select" name="lineCode">${options}</select></label>
            <label class="form-field full"><span>签收意见</span><textarea class="input" name="comment" rows="3" maxlength="1024"></textarea></label>
            <div class="form-error full" data-form-error hidden></div>
        </div></form>`;
        const content = Aps.openModal(`签收版本 #${flow.run.id}`, body, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="signForm">确认产线签收</button>`);
        const form = content.querySelector('#signForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            await performDecision(content, form, `/api/workflow/plans/runs/${flow.run.id}/sign`, {
                lineCode: form.elements.lineCode.value || null,
                comment: form.elements.comment.value.trim() || null
            });
        });
    }

    async function performDecision(content, form, endpoint, payload) {
        const submit = content.querySelector('button[type="submit"]');
        Aps.clearFormErrors(content);
        Aps.setBusy(submit, true, '处理中…');
        try {
            await Aps.api(endpoint, {method: 'POST', body: JSON.stringify(payload)});
            Aps.closeModal();
            Aps.toast('流程状态已更新', 'ok');
            await load();
        } catch (error) {
            Aps.showFormError(content, error);
            Aps.setBusy(submit, false);
        }
    }

    async function publish(flow, button) {
        if (!window.confirm(`确认发布排产版本 #${flow.run.id}？发布后车间将使用该版本。`)) return;
        Aps.setBusy(button, true, '发布中…');
        try {
            await Aps.api(`/api/schedule/runs/${flow.run.id}/publish`, {method: 'POST'});
            Aps.toast('排产版本已发布', 'ok');
            await load();
        } catch (error) {
            Aps.toast(error.message, 'warn');
            Aps.setBusy(button, false);
        }
    }

    function openDetail(flow) {
        const rows = flow.approvals.length ? flow.approvals.map(item => {
            const node = NODE_LABEL[item.node] || item.node;
            const status = APPROVAL_STATUS[item.status] || [item.status, 'gray'];
            return `<tr>
                <td>${Aps.esc(node)}${item.lineCode ? `<div class="cell-sub">${Aps.esc(item.lineCode)}</div>` : ''}</td>
                <td>${Aps.pill(status[0], status[1])}</td>
                <td>${Aps.fmtDateTime(item.requestedAt)}<div class="cell-sub">处理 ${Aps.fmtDateTime(item.actedAt)}</div></td>
                <td>${Aps.esc(item.requestedByName || '—')}
                    <div class="cell-sub">请求 #${item.requestedBy ?? '—'}</div>
                    <div class="cell-sub">处理：${Aps.esc(item.actedByName || '待处理')}${item.actedBy ? ` #${item.actedBy}` : ''}</div></td>
                <td>${Aps.esc(item.comment || '—')}</td>
            </tr>`;
        }).join('') : '<tr><td colspan="5" class="empty">尚未提交，无流转记录</td></tr>';
        Aps.openModal(`版本 #${flow.run.id} · 流转记录`, `
            <div class="table-wrap"><table class="data-table">
                <thead><tr><th>节点 / 产线</th><th>状态</th><th>时间</th><th>申请人 / 处理人</th><th>意见</th></tr></thead>
                <tbody>${rows}</tbody>
            </table></div>`, `<button class="btn" type="button" data-modal-close>关闭</button>`);
    }
})();
