(() => {
    'use strict';

    const {esc, icon} = Aps;

    async function createPreview({triggerType = 'MANUAL', note = '', parentRunId = null} = {}) {
        const body = {triggerType, note};
        if (parentRunId) body.parentRunId = parentRunId;
        const detail = await Aps.api('/api/schedule/preview', {
            method: 'POST',
            body: JSON.stringify(body)
        });
        return detail;
    }

    function openPreviewDialog({
        triggerType = 'MANUAL', onCreated, parentOptions = [], selectedParentRunId = null
    } = {}) {
        const triggers = [
            ['MANUAL', '手动试排'],
            ['ORDER_CHANGE', '订单新增或变更后试排'],
            ['URGENT_ORDER', '急单 / 插单（仍按交期排序）'],
            ['EQUIPMENT_FAILURE', '设备故障或停机后试排'],
            ['PERSON_LEAVE', '人员请假后试排']
        ];
        const parentField = parentOptions.length ? `
            <label class="form-field full">
                <span class="form-label">上一版 / 连续性与比较基准</span>
                <select class="select" name="parentRunId">
                    <option value="">系统默认（优先基线，其次当前发布版本）</option>
                    ${parentOptions.map(run => `<option value="${run.id}"${Number(run.id) === Number(selectedParentRunId) ? ' selected' : ''}>#${run.id} · ${esc(Aps.fmtDateTime(run.createdAt))} · ${esc(run.status || '')}</option>`).join('')}
                </select>
                <span class="field-hint">选择当前查看版本后，该版本中的人工锁定和冻结段会作为下一版的固定锚点，并生成与该版本的差异比较。</span>
            </label>` : '';
        const content = Aps.openModal('生成新的试排方案', `
            <form id="previewForm">
                <div class="form-grid">
                    <label class="form-field full">
                        <span class="form-label">触发原因</span>
                        <select class="select" name="triggerType">
                            ${triggers.map(([value, label]) => `<option value="${value}"${value === triggerType ? ' selected' : ''}>${label}</option>`).join('')}
                        </select>
                    </label>
                    ${parentField}
                    <label class="form-field full">
                        <span class="form-label">说明（可选）</span>
                        <textarea class="input" name="note" rows="3" maxlength="512" placeholder="例如：M03 轴承加工中心计划停机 4 小时"></textarea>
                    </label>
                </div>
                <div class="form-hint preview-hint">
                    ${icon('warning')} 试排会读取最新订单、工序进度、班次、停机和请假记录，生成独立版本；不会自动覆盖当前发布计划。
                </div>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="previewForm">${icon('play')}开始试排</button>`);
        content.querySelectorAll('[data-modal-close]').forEach(button =>
            button.addEventListener('click', Aps.closeModal));
        const form = content.querySelector('#previewForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const submit = content.querySelector('[type="submit"][form="previewForm"]');
            Aps.setBusy(submit, true, '正在计算…');
            try {
                const data = new FormData(form);
                const parentRunId = Number(data.get('parentRunId')) || null;
                const detail = await createPreview({
                    triggerType: data.get('triggerType'),
                    note: String(data.get('note') || '').trim(),
                    parentRunId
                });
                Aps.closeModal();
                Aps.toast(`试排方案 #${detail.run.id} 已生成`, 'success');
                if (onCreated) await onCreated(detail);
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(submit, false);
            }
        });
    }

    async function publishRun(runId, acknowledgeUnassigned = false) {
        if (!acknowledgeUnassigned && !window.confirm(
            `确认发布排产方案 #${runId}？\n\n旧发布版本会转为归档，任务快照仍保留；后续订单或报工变化不会自动修改本版本。`)) {
            return null;
        }
        try {
            const detail = await Aps.api(`/api/schedule/runs/${runId}/publish`, {
                method: 'POST',
                body: JSON.stringify({acknowledgeUnassigned})
            });
            Aps.toast(`方案 #${runId} 已发布`, 'success');
            return detail;
        } catch (error) {
            if (error.code !== 'UNASSIGNED_ACK_REQUIRED' || acknowledgeUnassigned) throw error;
            if (!window.confirm(`${error.message}\n\n未排出的工序不会被视为已派工。仍要发布这个不完整方案吗？`)) {
                return null;
            }
            return publishRun(runId, true);
        }
    }

    async function setBaseline(runId) {
        const detail = await Aps.api(`/api/schedule/runs/${runId}/baseline`, {method: 'POST'});
        Aps.toast(`方案 #${runId} 已设为比较基线`, 'success');
        return detail;
    }

    function runLabel(run) {
        return `#${run.id} · ${Aps.fmtDateTime(run.createdAt)} · ${Aps.runStatusPill(run.status)}${run.baseline ? Aps.pill('基线', 'purple') : ''}`;
    }

    async function taskDetail(task) {
        let lockState = null;
        let lockError = null;
        try {
            lockState = await Aps.api(`/api/schedule/tasks/${task.id}/lock-state`);
        } catch (error) {
            lockError = error;
        }
        renderTaskDetail(task, lockState, lockError);
    }

    function renderTaskDetail(task, lockState, lockError) {
        const canEdit = Aps.hasPermission('schedule:edit');
        const lockText = task.frozen ? '本版本已冻结' : task.locked ? '本版本记录为锁定' : '本版本未锁定';
        const allocatedQty = task.allocatedQty ?? task.orderQty;
        const items = [
            ['生产编号', task.orderKey],
            ['订单 ID', task.orderId],
            ['工序', `${task.opIndex + 1}. ${task.operationName}`],
            ['批次 / 拆分', `#${task.lotId || '—'}${task.lotNo ? ` · ${task.lotNo}` : ''} / 第 ${task.splitNo || 1} 段`],
            ['设备', task.equipmentCode || '未分配'],
            ['人员', task.personCode || '未分配'],
            ['开始', Aps.fmtDateTime(task.startAt)],
            ['结束', Aps.fmtDateTime(task.endAt)],
            ['标准 / 排产工时', `${task.standardMinutes} / ${task.scheduledMinutes} 分钟`],
            ['本拆分片段数量', `${allocatedQty} / 订单 ${task.orderQty}`],
            ['资源方式', task.unassigned ? '未排出' : task.alternative ? '跨组替代' : task.preferred ? '首选设备组' : '其他可用设备'],
            ['历史快照', lockText]
        ];
        let lockPanel = '';
        if (lockState) {
            const lotPill = lockState.lotLocked ? Aps.pill('本批次已锁', 'purple') : Aps.pill('本批次未锁', 'gray');
            const orderPill = lockState.orderLocked ? Aps.pill('订单工序已锁', 'purple') : Aps.pill('订单工序未锁', 'gray');
            const effectivePill = lockState.locked ? Aps.pill('当前生效：已锁定', 'blue') : Aps.pill('当前生效：未锁定', 'gray');
            lockPanel = `<section class="task-lock-panel">
                <div class="task-lock-head"><h3>当前锁状态</h3><div class="run-subbadges">${lotPill}${orderPill}${effectivePill}</div></div>
                <div class="form-hint">LOT 只锁定当前生产批次的这道工序；ORDER 锁定该订单工序的全部批次。解除 LOT 不会自动解除 ORDER。锁定会校验同一订单、批次、工序的全部拆分段。</div>
                ${canEdit ? `<form id="taskLockForm" class="task-lock-form">
                    <div class="form-grid">
                        <label class="form-field">
                            <span class="form-label">锁作用范围</span>
                            <select class="select" name="scope">
                                <option value="LOT">LOT · 当前批次工序</option>
                                <option value="ORDER">ORDER · 该订单工序全部批次</option>
                            </select>
                        </label>
                        <label class="form-field">
                            <span class="form-label">原因（必填，写入审计）</span>
                            <input class="input" name="reason" maxlength="500" required placeholder="例如：已与车间确认设备和开工时间">
                        </label>
                    </div>
                    <div class="form-hint">锁状态写回当前批次/订单工序，不改写历史版本。下次以包含本任务的版本作为 parent 试排时，将尽量原样保留设备、人员、开始时间和拆分数量；无法安全保留时会明确报冻结冲突，而不是静默移动。</div>
                    <div class="form-error" data-form-error hidden></div>
                    <div class="task-lock-actions">
                        <button class="btn small" type="submit" data-action="unlock">解除所选范围锁</button>
                        <button class="btn small primary" type="submit" data-action="lock">锁定所选范围</button>
                    </div>
                </form>` : '<div class="form-hint">当前账号有查看权限，但没有 schedule:edit 权限，不能锁定或解锁。</div>'}
            </section>`;
        } else {
            lockPanel = `<div class="form-error">${esc(lockError?.status === 403
                ? '当前账号的数据范围不允许读取或维护该订单的锁状态；上方仍为该历史版本的任务快照。'
                : `锁状态读取失败：${lockError?.message || '请稍后重试'}`)}</div>`;
        }
        const body = `<div class="detail-grid">${items.map(([label, value]) =>
            `<div class="detail-item"><div class="detail-label">${esc(label)}</div><div class="detail-value">${esc(value)}</div></div>`).join('')}</div>
            ${task.unassigned ? '<div class="form-error">该工序尚未排出，请检查设备/人员资格、班次或资源冲突。未分配任务不会从版本中丢弃，也不能安全锁定。</div>' : ''}
            ${lockPanel}`;
        const content = Aps.openModal(`${task.orderKey} · ${task.operationName}`, body,
            '<button class="btn primary" type="button" data-modal-close>知道了</button>');
        content.querySelectorAll('[data-modal-close]').forEach(button =>
            button.addEventListener('click', Aps.closeModal));
        const form = content.querySelector('#taskLockForm');
        form?.addEventListener('submit', async event => {
            event.preventDefault();
            const action = event.submitter?.dataset.action || 'lock';
            const locked = action === 'lock';
            const data = new FormData(form);
            const reason = String(data.get('reason') || '').trim();
            if (!reason) {
                Aps.showFormError(content, new Error('请填写锁定或解锁原因'));
                form.elements.reason.focus();
                return;
            }
            const submit = event.submitter;
            Aps.clearFormErrors(content);
            Aps.setBusy(submit, true, '提交中…');
            try {
                const updated = await Aps.api(`/api/schedule/tasks/${task.id}/${locked ? 'lock' : 'unlock'}`, {
                    method: 'POST',
                    body: JSON.stringify({reason, scope: data.get('scope')})
                });
                Aps.toast(`${locked ? '锁定' : '解锁'}已保存；下次以对应版本为基准试排时生效`, 'success');
                renderTaskDetail(task, updated, null);
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(submit, false);
            }
        });
    }

    function comparisonSummary(comparison) {
        if (!comparison) return '<div class="empty">该版本暂无比较结果</div>';
        return `<div class="compare-grid">
            <div class="card compare-card"><div class="compare-label">发生变化的任务</div><div class="compare-values"><span class="compare-new">${comparison.changed}</span></div></div>
            <div class="card compare-card"><div class="compare-label">开始时间变化</div><div class="compare-values"><span class="compare-new">${comparison.startChanges}</span></div></div>
            <div class="card compare-card"><div class="compare-label">设备变化</div><div class="compare-values"><span class="compare-new">${comparison.machineChanges}</span></div></div>
            <div class="card compare-card"><div class="compare-label">人员变化</div><div class="compare-values"><span class="compare-new">${comparison.personChanges ?? 0}</span></div></div>
            <div class="card compare-card"><div class="compare-label">冻结冲突</div><div class="compare-values"><span class="compare-new ${comparison.frozenConflicts ? 'text-red' : ''}">${comparison.frozenConflicts ?? 0}</span></div></div>
            <div class="card compare-card"><div class="compare-label">完工/延期受影响订单</div><div class="compare-values"><span class="compare-new">${comparison.impacts.length}</span></div></div>
        </div>
        <div class="table-wrap"><table class="data-table">
            <thead><tr><th>生产编号</th><th>原预计完工</th><th>新预计完工</th><th>变化</th><th>延期分钟（前 → 后）</th></tr></thead>
            <tbody>${comparison.impacts.length ? comparison.impacts.map(impact => `<tr>
                <td class="order-number">${esc(impact.orderKey)}</td>
                <td>${Aps.fmtDateTime(impact.beforeCompletionAt)}</td>
                <td>${Aps.fmtDateTime(impact.afterCompletionAt)}</td>
                <td class="${impact.deltaMinutes > 0 ? 'text-red' : 'text-green'}">${impact.deltaMinutes == null ? '—' : `${impact.deltaMinutes > 0 ? '+' : ''}${impact.deltaMinutes} 分钟`}</td>
                <td class="num">${impact.beforeLateMinutes} → ${impact.afterLateMinutes}</td>
            </tr>`).join('') : '<tr><td colspan="5" class="empty">没有订单完工时间或延期分钟变化</td></tr>'}</tbody>
        </table></div>`;
    }

    function openComparison(comparison, title = '版本影响对比') {
        const content = Aps.openModal(title, `<div id="comparisonBody">${comparisonSummary(comparison)}</div>`,
            '<button class="btn primary" type="button" data-modal-close>关闭</button>');
        content.querySelector('[data-modal-close]')?.addEventListener('click', Aps.closeModal);
    }

    function exportTasksCsv(detail) {
        const run = detail.run;
        Aps.downloadCsv(`排产方案-${run.id}.csv`,
            ['版本', '生产编号', '订单ID', '工序序号', '工序', '设备', '人员', '开始时间', '结束时间', '标准分钟', '排产分钟', '数量', '首选', '替代', '未分配'],
            detail.tasks.map(task => [
                run.id, task.orderKey, task.orderId, task.opIndex + 1, task.operationName,
                task.equipmentCode, task.personCode, task.startAt, task.endAt,
                task.standardMinutes, task.scheduledMinutes, task.orderQty,
                task.preferred ? '是' : '否', task.alternative ? '是' : '否', task.unassigned ? '是' : '否'
            ]));
        Aps.toast('CSV 已导出', 'success');
    }

    window.ScheduleUi = {
        createPreview, openPreviewDialog, publishRun, setBaseline, runLabel,
        taskDetail, comparisonSummary, openComparison, exportTasksCsv
    };
})();
