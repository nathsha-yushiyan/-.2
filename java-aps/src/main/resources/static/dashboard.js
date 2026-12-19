(() => {
    'use strict';

    const state = {detail: null, runs: [], source: 'latest'};
    const el = id => document.getElementById(id);
    const canPublish = () => Aps.hasPermission('schedule:publish');
    const canEdit = () => Aps.hasPermission('schedule:edit');
    const globalScopeAllowed = () => Aps.getUser()?.dataScope === 'ALL';
    const scopeText = run => {
        if (!run?.scopeFiltered) return '';
        const scope = Aps.getUser()?.dataScope;
        if (scope === 'SELF') return '仅本人任务';
        if (scope === 'LINE_SELF') return '授权产线 + 本人任务';
        return '仅授权产线';
    };

    async function load() {
        await Promise.all([loadDetail(), loadRuns()]);
    }

    async function loadDetail(source = state.source) {
        state.source = source;
        try {
            state.detail = await Aps.api(source === 'current' ? '/api/schedule/current' : '/api/schedule/runs/latest');
        } catch (error) {
            if (error.status === 404) {
                state.detail = null;
            } else {
                Aps.toast(error.message, 'warn');
                state.detail = null;
            }
        }
        render();
    }

    async function loadRuns() {
        try {
            state.runs = await Aps.api('/api/schedule/runs');
        } catch (error) {
            state.runs = [];
            el('runTableBody').innerHTML = `<tr><td colspan="8" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
        renderRuns();
    }

    function render() {
        const detail = state.detail;
        const metrics = detail?.run?.metrics;
        renderContext(detail);
        renderKpis(metrics);
        renderRisks(detail);
        renderLoads(metrics);
        renderAdvice(detail);
    }

    function renderContext(detail) {
        if (!detail) {
            const canCreate = canEdit() && globalScopeAllowed();
            el('runContext').innerHTML = `<div class="run-banner empty-banner">
                <div><strong>${canCreate ? '还没有排产版本' : '当前范围内没有可显示的排产结果'}</strong><span>${canCreate
                    ? '生成第一份试排后，这里会显示交期风险、甘特任务和设备负荷。'
                    : '全厂试排仅允许全厂数据范围账号操作；已有版本只会显示当前范围内的任务和订单。'}</span></div>
                ${canCreate ? '<button class="btn primary" id="firstPreviewBtn" type="button">'
                    + `${Aps.icon('play')}生成第一版试排</button>` : ''}
            </div>`;
            el('firstPreviewBtn')?.addEventListener('click', openPreview);
            return;
        }
        const run = detail.run;
        const comparison = detail.comparison;
        const globalWriteAllowed = globalScopeAllowed() && !run.scopeFiltered;
        el('runContext').innerHTML = `<div class="run-banner">
            <div class="run-banner-main">
                <div class="run-banner-title">
                    ${state.source === 'current' ? '当前发布计划' : '最新排产版本'} #${run.id}
                    ${Aps.runStatusPill(run.status)}
                    ${run.baseline ? Aps.pill('比较基线', 'purple') : ''}
                    ${state.source === 'latest' && run.status === 'DRAFT' ? Aps.pill('尚未发布到现场', 'amber') : ''}
                    ${run.scopeFiltered ? Aps.pill(`数据范围：${scopeText(run)}`, 'amber') : ''}
                </div>
                <div class="run-banner-sub">${Aps.fmtDateTime(run.createdAt)} · ${Aps.esc(run.note || '未填写说明')}
                    ${run.parentRunId ? ` · 父版本 #${run.parentRunId}` : ''}
                    ${run.scopeFiltered ? ' · 指标仅按当前范围内可见任务和订单重算' : ''}</div>
            </div>
            <div class="run-banner-actions">
                ${state.source === 'latest' ? '<button class="btn small" id="currentBtn" type="button">查看当前发布</button>' : '<button class="btn small" id="latestBtn" type="button">查看最新版本</button>'}
                <a class="btn small" href="/gantt.html?run=${run.id}">打开甘特</a>
                ${comparison ? `<button class="btn small" id="comparisonBtn" type="button">影响变化 ${comparison.changed}</button>` : ''}
                ${canPublish() && globalWriteAllowed && run.status === 'DRAFT' ? `<button class="btn small primary" id="publishBtn" type="button">发布此版</button>` : ''}
                ${canEdit() && globalWriteAllowed && !run.baseline ? `<button class="btn small" id="baselineBtn" type="button">设为基线</button>` : ''}
            </div>
        </div>`;
        el('currentBtn')?.addEventListener('click', () => loadDetail('current'));
        el('latestBtn')?.addEventListener('click', () => loadDetail('latest'));
        el('comparisonBtn')?.addEventListener('click', () => ScheduleUi.openComparison(comparison));
        el('publishBtn')?.addEventListener('click', async event => {
            try {
                Aps.setBusy(event.currentTarget, true, '发布中…');
                const updated = await ScheduleUi.publishRun(run.id);
                if (updated) await loadDetail(state.source);
            } catch (error) {
                Aps.toast(error.message, 'warn');
                Aps.setBusy(event.currentTarget, false);
            }
        });
        el('baselineBtn')?.addEventListener('click', async event => {
            try {
                Aps.setBusy(event.currentTarget, true);
                await ScheduleUi.setBaseline(run.id);
                await loadDetail(state.source);
                await loadRuns();
            } catch (error) {
                Aps.toast(error.message, 'warn');
                Aps.setBusy(event.currentTarget, false);
            }
        });
    }

    function renderKpis(metrics) {
        const cards = [
            {label: '活跃订单', value: metrics ? metrics.active : '—', unit: '单', icon: 'orders', foot: metrics ? `共 ${metrics.total} 单（含已完成）` : '生成试排后统计', color: 'blue'},
            {label: '准时交付率', value: metrics ? Aps.fmtPercent(metrics.onTimeRate) : '—', unit: '', icon: 'check', foot: metrics ? `${metrics.onTime} 单可在交期内完成` : '按当前版本预计完工', color: 'green'},
            {label: '延期风险', value: metrics ? metrics.late : '—', unit: '单', icon: 'warning', foot: metrics ? `未来 3 天到期 ${metrics.due3} 单` : '含无法排出的工序', color: 'red'},
            {label: '准备未齐预警', value: metrics ? metrics.prepAlertCount : '—', unit: '单', icon: 'clock', foot: metrics ? `瓶颈 ${metrics.bottleneckCount} 处 · 替代任务 ${metrics.altTasks} 道` : '物料 / 程序就绪情况', color: 'amber'}
        ];
        el('kpiGrid').innerHTML = cards.map(card => `<section class="card kpi kpi-${card.color}">
            <div class="kpi-top"><span>${card.label}</span><span class="kpi-icon">${Aps.icon(card.icon)}</span></div>
            <div class="kpi-value">${card.value}<small>${card.unit}</small></div>
            <div class="kpi-foot">${card.foot}</div>
        </section>`).join('');
    }

    function renderRisks(detail) {
        if (!detail) {
            el('riskBody').innerHTML = '<tr><td colspan="5" class="empty">暂无排产结果，请先生成试排</td></tr>';
            return;
        }
        const orders = detail.orders || [];
        const risks = orders.filter(order => order.risk !== 'done')
            .sort((a, b) => {
                const rank = {late: 0, urgent: 1, soon: 2, normal: 3};
                return (rank[a.risk] ?? 9) - (rank[b.risk] ?? 9)
                    || String(a.dueAt).localeCompare(String(b.dueAt))
                    || a.orderId - b.orderId;
            }).slice(0, 10);
        el('riskSub').textContent = `共 ${orders.filter(o => o.risk !== 'done').length} 个未完成订单，显示风险最高的前 10 个`;
        el('riskBody').innerHTML = risks.length ? risks.map(order => {
            const missing = [!order.materialReady ? '物料' : null, !order.programReady ? '程序' : null].filter(Boolean);
            return `<tr>
                <td><a class="order-number" href="/index.html?orderId=${order.orderId}">${Aps.esc(order.orderKey)}</a>
                    <div class="product-sub">${Aps.esc(order.productName || '—')}${missing.length ? ` · 缺${missing.join('/')}` : ''}</div></td>
                <td class="due-date">${Aps.fmtDateTime(order.dueAt)}
                    ${order.lateMinutes > 0 ? `<div class="due-state overdue">预计晚 ${order.lateMinutes} 分钟</div>` : ''}</td>
                <td>${order.completionAt ? Aps.fmtDateTime(order.completionAt) : '<span class="text-red">未排出</span>'}</td>
                <td class="num">${Aps.fmtNumber(order.remainingQty)}</td>
                <td>${Aps.riskPill(order.risk)}</td>
            </tr>`;
        }).join('') : '<tr><td colspan="5" class="empty">当前没有未完成订单</td></tr>';
    }

    function renderLoads(metrics) {
        if (!metrics) {
            el('bottleneckBody').innerHTML = '<div class="empty">生成试排后显示设备负荷</div>';
            return;
        }
        const loads = [...(metrics.machineLoads || [])]
            .sort((a, b) => b.utilization - a.utilization).slice(0, 5);
        el('bottleneckBody').innerHTML = loads.length ? loads.map(load => {
            const percent = Math.round(load.utilization * 100);
            const level = percent >= 85 ? 'red' : percent >= 70 ? 'amber' : 'green';
            return `<div class="load-row">
                <div class="load-name" title="${Aps.esc(load.name || load.code)}">${Aps.esc(load.code)} · ${Aps.esc(load.name || '')}</div>
                <div class="mini-bar"><i class="${level}" style="width:${Math.min(100, percent)}%"></i></div>
                <div class="load-value ${percent >= 85 ? 'text-red' : ''}">${percent}%</div>
            </div>`;
        }).join('') : '<div class="empty">暂无设备数据</div>';
    }

    function renderAdvice(detail) {
        if (!detail) {
            el('scheduleAdvice').textContent = '先维护订单、工艺和生产日历，再生成试排。当前不计算效率系数和客户优先级，所有订单按交期优先排序。';
            return;
        }
        const metrics = detail.run.metrics || {};
        const unassigned = detail.tasks.filter(task => task.unassigned).length;
        const notReady = detail.orders.filter(order => order.remainingQty > 0
            && (!order.materialReady || !order.programReady)).length;
        const advice = [];
        if (metrics.late) advice.push(`${metrics.late} 单存在延期或未排出风险，建议先核查瓶颈和未分配工序。`);
        if (unassigned) advice.push(`${unassigned} 道工序未排出，需要检查设备/人员资格与可用日历。`);
        if (metrics.bottleneckCount) advice.push(`${metrics.bottleneckCount} 台设备未来 3 天负荷达到 85% 以上。`);
        if (notReady) advice.push(`${notReady} 个活跃订单存在物料或程序未就绪，发布前需与准备人员确认。`);
        if (!advice.length) advice.push('当前未发现明显延期或高负荷瓶颈。发布前仍需核对现场物料、程序和人员实际出勤。');
        el('scheduleAdvice').textContent = advice.join(' ');
    }

    function renderRuns() {
        if (!state.runs.length) {
            el('runTableBody').innerHTML = '<tr><td colspan="8" class="empty">还没有排产版本</td></tr>';
            return;
        }
        el('runTableBody').innerHTML = state.runs.slice(0, 8).map(run => {
            const metrics = run.metrics || {};
            return `<tr>
                <td><a class="order-number" href="/gantt.html?run=${run.id}">#${run.id}</a>${run.parentRunId ? `<div class="product-sub">父版 #${run.parentRunId}</div>` : ''}</td>
                <td>${Aps.fmtDateTime(run.createdAt)}</td>
                <td>${Aps.esc({MANUAL: '手动试排', ORDER_CHANGE: '订单变更', URGENT_ORDER: '急单/插单', EQUIPMENT_FAILURE: '设备故障', PERSON_LEAVE: '人员请假'}[run.triggerType] || run.triggerType || '—')}</td>
                <td>${Aps.runStatusPill(run.status)}${run.baseline ? ' ' + Aps.pill('基线', 'purple') : ''}
                    ${run.scopeFiltered ? `<div class="product-sub" title="版本指标仅全厂范围保存；当前列表不返回全厂指标">仅显示数据范围</div>` : ''}</td>
                <td class="num">${metrics.totalTasks ?? '—'} / ${metrics.altTasks ?? '—'}</td>
                <td class="num ${metrics.late ? 'text-red' : ''}">${metrics.late ?? '—'}</td>
                <td class="run-note" title="${Aps.esc(run.note || '')}">${Aps.esc(run.note || '—')}</td>
                <td><div class="row-actions">
                    <a class="btn small" href="/gantt.html?run=${run.id}">查看</a>
                    ${canPublish() && globalScopeAllowed() && !run.scopeFiltered && run.status === 'DRAFT' ? `<button class="btn small primary" data-publish="${run.id}" type="button">发布</button>` : ''}
                </div></td>
            </tr>`;
        }).join('');
        el('runTableBody').querySelectorAll('[data-publish]').forEach(button => {
            button.addEventListener('click', async () => {
                const id = Number(button.dataset.publish);
                try {
                    const updated = await ScheduleUi.publishRun(id);
                    if (updated) await load();
                } catch (error) {
                    Aps.toast(error.message, 'warn');
                }
            });
        });
    }

    function openPreview() {
        if (!canEdit()) {
            Aps.toast('当前账号没有试排权限', 'warn');
            return;
        }
        if (!globalScopeAllowed()) {
            Aps.toast('试排会生成全厂计划，仅允许全厂数据范围的账号操作', 'warn');
            return;
        }
        ScheduleUi.openPreviewDialog({
            onCreated: async detail => {
                window.location.href = `/gantt.html?run=${detail.run.id}`;
            }
        });
    }

    el('refreshBtn').addEventListener('click', async event => {
        Aps.setBusy(event.currentTarget, true);
        try {
            await load();
            Aps.toast('已刷新', 'success');
        } finally {
            Aps.setBusy(event.currentTarget, false);
        }
    });
    el('previewBtn').addEventListener('click', openPreview);
    document.addEventListener('aps:user', () => {
        renderContext(state.detail);
        renderRuns();
    });
    Aps.whenUserReady().then(load);
})();
