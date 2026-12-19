(() => {
    'use strict';

    const DAY = 86400000;
    const state = {
        runs: [], detail: null, resources: null, resourceType: 'equipment',
        range: 'all', lineFilter: 'all', orderLineById: new Map(),
        serverNow: null, comparison: null, comparisonBase: null
    };
    const el = id => document.getElementById(id);
    const canEdit = () => Aps.hasPermission('schedule:edit');
    const canPublish = () => Aps.hasPermission('schedule:publish');
    const globalScopeAllowed = () => Aps.getUser()?.dataScope === 'ALL';
    const scopeText = run => {
        if (!run?.scopeFiltered) return '';
        const scope = Aps.getUser()?.dataScope;
        if (scope === 'SELF') return '仅本人任务';
        if (scope === 'LINE_SELF') return '授权产线 + 本人任务';
        return '仅授权产线';
    };
    const taskById = new Map();

    async function init() {
        bindEvents();
        await Aps.whenUserReady();
        try {
            state.resources = await Aps.api('/api/master/resources');
            state.serverNow = state.resources.loadedAt ? new Date(state.resources.loadedAt) : new Date();
        } catch (error) {
            state.serverNow = new Date();
        }
        await loadRuns();
    }

    function bindEvents() {
        el('runSelect').addEventListener('change', event => loadRun(Number(event.target.value)));
        el('rangeSelect').addEventListener('change', event => {
            state.range = event.target.value;
            renderChart();
        });
        el('lineFilter').addEventListener('change', event => {
            state.lineFilter = event.target.value;
            renderChart();
            renderUnassigned();
        });
        el('resourceTabs').addEventListener('click', event => {
            const button = event.target.closest('[data-resource]');
            if (!button) return;
            state.resourceType = button.dataset.resource;
            el('resourceTabs').querySelectorAll('.filter-tab').forEach(tab =>
                tab.classList.toggle('active', tab === button));
            renderChart();
        });
        el('previewBtn').addEventListener('click', openPreview);
        el('scenarioBtn').addEventListener('click', openScenario);
        el('compareBtn').addEventListener('click', openCompare);
        el('validationBtn').addEventListener('click', openValidation);
        el('csvBtn').addEventListener('click', () => {
            if (state.detail) ScheduleUi.exportTasksCsv(state.detail);
        });
        el('publishBtn').addEventListener('click', publishCurrent);
        el('baselineBtn').addEventListener('click', setBaselineCurrent);
        el('closeComparisonBtn').addEventListener('click', () => {
            el('comparisonCard').hidden = true;
            state.comparison = null;
        });
        el('ganttChart').addEventListener('click', event => {
            const bar = event.target.closest('[data-task-id]');
            if (!bar || !state.detail) return;
            const task = state.detail.tasks.find(item => item.id === Number(bar.dataset.taskId));
            if (task) ScheduleUi.taskDetail(task);
        });
        document.addEventListener('aps:user', updateRunActions);
    }

    async function loadRuns() {
        try {
            state.runs = await Aps.api('/api/schedule/runs');
        } catch (error) {
            Aps.toast(error.message, 'warn');
            state.runs = [];
        }
        const requested = Number(new URLSearchParams(window.location.search).get('run'));
        const selected = state.runs.find(run => run.id === requested) || state.runs[0];
        el('runSelect').innerHTML = state.runs.length ? state.runs.map(run => {
            const status = {DRAFT: '草稿', PUBLISHED: '已发布', ARCHIVED: '已归档'}[run.status] || run.status;
            return `<option value="${run.id}"${selected && run.id === selected.id ? ' selected' : ''}>#${run.id} · ${Aps.fmtDateTime(run.createdAt)} · ${status}${run.baseline ? ' · 基线' : ''}</option>`;
        }).join('') : '<option value="">暂无排产版本</option>';
        el('runSelect').disabled = !state.runs.length;
        if (selected) await loadRun(selected.id, false);
        else renderNoRun();
    }

    async function loadRun(runId, updateUrl = true) {
        if (!runId) return;
        try {
            state.detail = await Aps.api(`/api/schedule/runs/${runId}`);
            state.orderLineById = new Map((state.detail.orders || []).map(order => [order.orderId, order]));
            state.comparison = state.detail.comparison || null;
            state.comparisonBase = state.detail.run.parentRunId || null;
            if (updateUrl) {
                const url = new URL(window.location.href);
                url.searchParams.set('run', runId);
                window.history.replaceState({}, '', url);
            }
            renderDetail();
        } catch (error) {
            Aps.toast(error.message, 'warn');
        }
    }

    function renderNoRun() {
        el('runSummary').textContent = '尚无排产版本';
        const canCreate = canEdit() && globalScopeAllowed();
        el('runSubbar').innerHTML = `<span class="run-subtext">${canCreate
            ? '生成第一版试排后可查看设备与人员任务。'
            : '当前账号只能查看授权范围内的已有版本；全厂试排仅允许全厂数据范围账号操作。'}</span>`;
        el('ganttChart').innerHTML = Aps.emptyState('还没有可显示的排产任务',
            canCreate ? '<button class="btn primary" id="emptyPreviewBtn" type="button">生成第一版试排</button>'
                : '如需生成全厂试排，请联系具有全厂数据范围的计划员');
        el('emptyPreviewBtn')?.addEventListener('click', openPreview);
        el('unassignedCard').hidden = true;
        [el('compareBtn'), el('validationBtn'), el('csvBtn'), el('publishBtn'), el('baselineBtn')].forEach(button => button.disabled = true);
        el('previewBtn').disabled = !canCreate;
        el('previewBtn').title = canCreate ? '' : '全厂试排仅允许全厂数据范围账号操作';
        updateScenarioAction(null);
    }

    function renderDetail() {
        const {run} = state.detail;
        const metrics = run.metrics || {};
        el('runSummary').textContent = `当前查看 #${run.id} · ${Aps.fmtDateTime(run.createdAt)} · ${run.note || '未填写说明'}`;
        const validation = state.detail.validation;
        let validationPill = Aps.pill('历史版本无校验快照', 'gray');
        if (validation) {
            if (validation.errorCount > 0) {
                validationPill = Aps.pill(`校验发现 ${validation.errorCount} 项冲突`, 'red');
            } else if (validation.warningCount > 0) {
                validationPill = Aps.pill(`无硬冲突 · ${validation.warningCount} 项提醒`, 'amber');
            } else {
                validationPill = Aps.pill('排产校验通过', 'green');
            }
        } else if (run.scopeFiltered) {
            validationPill = Aps.pill('受限范围不返回全厂校验', 'gray');
        }
        el('runSubbar').innerHTML = `<div class="run-subbadges">
            ${Aps.runStatusPill(run.status)}
            ${validationPill}
            ${run.baseline ? Aps.pill('比较基线', 'purple') : ''}
            ${run.parentRunId ? Aps.pill(`父版本 #${run.parentRunId}`, 'blue') : ''}
            ${run.scopeFiltered ? Aps.pill(`数据范围：${scopeText(run)}`, 'amber') : ''}
            <span class="run-subtext">任务 ${metrics.totalTasks ?? state.detail.tasks.length} 道 · 替代 ${metrics.altTasks ?? 0} 道 · 延期 ${metrics.late ?? 0} 单 · 总排产 ${Aps.fmtHours(metrics.totalScheduledMinutes)}</span>
        </div>`;
        updateRunActions();
        populateLineFilter();
        renderChart();
        renderUnassigned();
        renderComparison();
    }

    function updateRunActions() {
        if (!state.detail) return;
        const run = state.detail.run;
        const globalWriteAllowed = globalScopeAllowed() && !run.scopeFiltered;
        el('compareBtn').disabled = state.runs.length < 2;
        el('validationBtn').disabled = false;
        el('csvBtn').disabled = false;
        el('previewBtn').disabled = !globalWriteAllowed;
        el('previewBtn').title = globalWriteAllowed ? '' : '全厂试排仅允许全厂数据范围账号操作';
        updateScenarioAction(run);
        const validationMissing = globalWriteAllowed && !state.detail.validation;
        const blockedByValidation = validationMissing || state.detail.validation?.errorCount > 0;
        const validationTitle = validationMissing
            ? '历史版本没有校验快照，请重新试排后再发布'
            : (state.detail.validation?.errorCount > 0 ? '请先处理排产校验中的硬冲突' : '');
        el('publishBtn').hidden = !canPublish() || run.status !== 'DRAFT' || !globalWriteAllowed;
        el('publishBtn').disabled = blockedByValidation;
        el('publishBtn').title = !globalWriteAllowed
            ? '发布全厂版本仅允许全厂数据范围账号操作'
            : validationTitle;
        el('baselineBtn').hidden = !canEdit() || !globalWriteAllowed;
        el('baselineBtn').disabled = run.baseline;
        el('baselineBtn').textContent = run.baseline ? '当前已是基线' : '设为基线';
        el('baselineBtn').title = globalWriteAllowed ? '' : '设置全厂基线仅允许全厂数据范围账号操作';
    }

    function resourceName(code, type) {
        if (!code || !state.resources) return '';
        const list = type === 'equipment' ? state.resources.equipment : state.resources.people;
        return list.find(item => item.code === code)?.name || '';
    }

    function lineInfo(orderId) {
        const outcome = state.orderLineById.get(orderId);
        const code = outcome?.lineCode || '';
        const line = (state.resources?.lines || []).find(item => item.code === code);
        return {
            key: code || '__unrecorded__',
            code,
            name: code ? (line?.shortName || line?.name || code) : '未记录产线',
            fullName: code ? (line?.name || code) : '旧版本未保存产线，当前订单也未匹配到产线',
            color: /^#[0-9a-fA-F]{6}$/.test(line?.color || '') ? line.color : '#64748b',
            source: outcome?.lineSource || (code ? 'PLAN_SNAPSHOT' : 'UNRECORDED')
        };
    }

    function taskMatchesLine(task) {
        return state.lineFilter === 'all' || lineInfo(task.orderId).key === state.lineFilter;
    }

    function populateLineFilter() {
        const select = el('lineFilter');
        if (!select) return;
        const lines = state.resources?.lines || [];
        const byCode = new Map(lines.map(line => [line.code, line]));
        const codes = new Set();
        for (const outcome of state.detail.orders || []) {
            if (outcome.lineCode) codes.add(outcome.lineCode);
        }
        for (const task of state.detail.tasks || []) {
            const code = lineInfo(task.orderId).code;
            if (code) codes.add(code);
        }
        const ordered = [
            ...lines.filter(line => codes.has(line.code)).map(line => line.code),
            ...[...codes].filter(code => !byCode.has(code)).sort((a, b) => a.localeCompare(b))
        ];
        const hasUnrecorded = (state.detail.orders || []).some(order => !order.lineCode)
            || (state.detail.tasks || []).some(task => !lineInfo(task.orderId).code);
        const options = [`<option value="all">全部产线（${state.detail.orders?.length || 0} 单）</option>`];
        options.push(...ordered.map(code => {
            const line = byCode.get(code);
            const name = line?.shortName || line?.name || code;
            return `<option value="${Aps.esc(code)}">${Aps.esc(name)} · ${Aps.esc(code)}</option>`;
        }));
        if (hasUnrecorded) {
            options.push('<option value="__unrecorded__">未记录产线 / 待核对</option>');
        }
        if (state.lineFilter !== 'all'
            && state.lineFilter !== '__unrecorded__'
            && !ordered.includes(state.lineFilter)) {
            state.lineFilter = 'all';
        }
        if (state.lineFilter === '__unrecorded__' && !hasUnrecorded) state.lineFilter = 'all';
        select.innerHTML = options.join('');
        select.value = state.lineFilter;
    }

    function renderChart() {
        if (!state.detail) return;
        const tasks = state.detail.tasks.filter(task => !task.unassigned && task.startAt && task.endAt
            && taskMatchesLine(task));
        const unassigned = state.detail.tasks.filter(task => (task.unassigned || !task.startAt || !task.endAt)
            && taskMatchesLine(task));
        const now = state.serverNow instanceof Date && !Number.isNaN(state.serverNow) ? state.serverNow : new Date();
        let base;
        let end;
        if (state.range === 'all') {
            if (!tasks.length) {
                base = startOfDay(now);
                end = new Date(base.getTime() + DAY);
            } else {
                const min = Math.min(...tasks.map(task => parseTime(task.startAt)));
                const max = Math.max(...tasks.map(task => parseTime(task.endAt)));
                base = startOfDay(new Date(min));
                end = new Date(startOfDay(new Date(max)).getTime() + DAY);
            }
        } else {
            const days = Number(state.range);
            base = startOfDay(now);
            end = new Date(base.getTime() + days * DAY);
        }
        const visible = tasks.filter(task => parseTime(task.endAt) > base.getTime()
            && parseTime(task.startAt) < end.getTime());
        const dayCount = Math.max(1, Math.round((end.getTime() - base.getTime()) / DAY));
        const dayWidth = dayCount > 21 ? 72 : 92;
        const groups = new Map();
        const resources = state.resourceType === 'equipment'
            ? (state.resources?.equipment || [])
            : (state.resources?.people || []);
        const resourceRank = new Map(resources.map((resource, index) => [resource.code, index]));
        const lineRank = new Map((state.resources?.lines || []).map((line, index) => [line.code, index]));
        const lineStats = new Map();
        visible.forEach(task => {
            const line = lineInfo(task.orderId);
            const code = state.resourceType === 'equipment' ? task.equipmentCode : task.personCode;
            const resourceKey = code || 'UNASSIGNED';
            const key = `${line.key}\u0000${resourceKey}`;
            if (!groups.has(key)) {
                const resource = resources.find(item => item.code === code);
                groups.set(key, {
                    key,
                    line,
                    code,
                    name: resource?.name || resourceName(code, state.resourceType) || (code ? code : '未分配'),
                    meta: resource
                        ? (state.resourceType === 'equipment'
                            ? [resource.machineGroup, resource.spec].filter(Boolean).join(' · ')
                            : `${(resource.equipmentCodes || []).length} 项设备资格`)
                        : (code ? '' : '缺少可用资源'),
                    tasks: []
                });
            }
            groups.get(key).tasks.push(task);
            const stat = lineStats.get(line.key) || {count: 0, legacy: false};
            stat.count += 1;
            lineStats.set(line.key, stat);
        });
        for (const order of state.detail.orders || []) {
            if (order.lineSource !== 'CURRENT_ORDER' || !order.lineCode) continue;
            const key = order.lineCode;
            if (lineStats.has(key)) lineStats.get(key).legacy = true;
        }
        const activeGroups = [...groups.values()]
            .filter(group => group.tasks.length)
            .sort((a, b) => {
                const lineA = lineRank.has(a.line.code) ? lineRank.get(a.line.code) : Number.MAX_SAFE_INTEGER;
                const lineB = lineRank.has(b.line.code) ? lineRank.get(b.line.code) : Number.MAX_SAFE_INTEGER;
                if (lineA !== lineB) return lineA - lineB;
                if (a.line.code !== b.line.code) return a.line.code.localeCompare(b.line.code);
                const resourceA = resourceRank.has(a.code) ? resourceRank.get(a.code) : Number.MAX_SAFE_INTEGER;
                const resourceB = resourceRank.has(b.code) ? resourceRank.get(b.code) : Number.MAX_SAFE_INTEGER;
                if (resourceA !== resourceB) return resourceA - resourceB;
                return String(a.code || '').localeCompare(String(b.code || ''));
            });
        if (!activeGroups.length) {
            el('ganttChart').innerHTML = Aps.emptyState('所选日期范围内没有任务',
                state.range !== 'all' ? '<button class="btn small" id="showAllRangeBtn" type="button">查看全部日期</button>' : '可切换人员视图或生成新的试排');
            el('showAllRangeBtn')?.addEventListener('click', () => {
                el('rangeSelect').value = 'all';
                state.range = 'all';
                renderChart();
            });
            el('ganttNote').textContent = `未分配任务 ${unassigned.length} 道；当前时间线 ${Aps.fmtDateTime(Aps.toDateTimeInput(base))} 至 ${Aps.fmtDateTime(Aps.toDateTimeInput(end))}`;
            return;
        }
        const days = Array.from({length: dayCount}, (_, index) => new Date(base.getTime() + index * DAY));
        const totalWidth = dayCount * dayWidth;
        const nowLeft = (now.getTime() - base.getTime()) / DAY * dayWidth;
        const showNow = nowLeft >= 0 && nowLeft <= totalWidth;
        const head = `<div class="gantt-head">
            <div class="gantt-corner">${state.resourceType === 'equipment' ? '设备 / 规格' : '人员 / 设备资格'}</div>
            <div class="gantt-days" style="grid-template-columns:repeat(${dayCount},${dayWidth}px)">
                ${days.map(day => `<div class="gantt-day"><div class="gantt-date">${day.getMonth() + 1}/${day.getDate()}</div><div class="gantt-week">${weekday(day)}</div></div>`).join('')}
            </div>
        </div>`;
        const lineResourceCounts = new Map();
        activeGroups.forEach(group => {
            lineResourceCounts.set(group.line.key, (lineResourceCounts.get(group.line.key) || 0) + 1);
        });
        let currentLineKey = null;
        const rows = activeGroups.map(group => {
            let lineBand = '';
            if (group.line.key !== currentLineKey) {
                currentLineKey = group.line.key;
                const stat = lineStats.get(group.line.key) || {count: 0, legacy: false};
                const sourceTitle = stat.legacy
                    ? '此版本生成时未保存产线，当前按销售订单产线兼容显示，不代表历史排产快照。'
                    : group.line.fullName;
                lineBand = `<div class="gantt-line-band" style="--line-color:${group.line.color};background:${group.line.color}14">
                    <div class="gantt-line-label" title="${Aps.esc(sourceTitle)}">
                        <span class="line-band-mark" style="background:${group.line.color}"></span>
                        <div class="line-band-text"><strong>${Aps.esc(group.line.name)}</strong>
                        <span>${group.line.code ? `${Aps.esc(group.line.code)} · ` : ''}${stat.count} 道工序 · ${lineResourceCounts.get(group.line.key)} 个资源行</span></div>
                        ${stat.legacy ? '<span class="line-legacy-tag">旧版按当前订单归属</span>' : ''}
                    </div>
                    <div class="gantt-line-track" style="width:${totalWidth}px"><span>订单产线分区</span></div>
                </div>`;
            }
            const bars = group.tasks.map(task => {
                const start = parseTime(task.startAt);
                const finish = parseTime(task.endAt);
                const clippedStart = Math.max(start, base.getTime());
                const clippedEnd = Math.min(finish, end.getTime());
                const left = (clippedStart - base.getTime()) / DAY * dayWidth;
                const width = Math.max(4, (clippedEnd - clippedStart) / DAY * dayWidth - 2);
                const color = task.alternative ? '#16835b' : groupColor(task.operationGroup);
                const label = `${task.orderKey} · ${task.operationName}`;
                return `<button class="task-bar${task.alternative ? ' alt' : ''}" type="button"
                    data-task-id="${task.id}" title="${Aps.esc(label)}&#10;${Aps.fmtDateTime(task.startAt)} → ${Aps.fmtDateTime(task.endAt)}&#10;${Aps.esc(task.equipmentCode || '')} / ${Aps.esc(task.personCode || '')}"
                    style="left:${left + 1}px;width:${width}px;background:${color}">
                    ${Aps.esc(label)}${width > 150 ? `<small>${Aps.fmtTime(task.startAt)}–${Aps.fmtTime(task.endAt)}</small>` : ''}
                </button>`;
            }).join('');
            return `${lineBand}<div class="gantt-row line-resource-row" style="--line-color:${group.line.color}">
                <div class="gantt-label"><span class="machine-dot" style="background:${group.line.color}"></span><div class="resource-label-text">
                    <div class="machine-name">${Aps.esc(group.code || '未分配')} · ${Aps.esc(group.name)}</div>
                    <div class="machine-meta">${Aps.esc(group.meta || '—')}</div></div></div>
                <div class="gantt-track" style="width:${totalWidth}px;background-size:${dayWidth}px 100%">
                    ${showNow ? `<i class="now-line" style="left:${nowLeft}px"></i>` : ''}
                    ${bars}
                </div>
            </div>`;
        }).join('');
        el('ganttChart').innerHTML = `<div class="gantt" style="--label-w:190px">${head}${rows}</div>`;
        const lineCount = new Set(activeGroups.map(group => group.line.key)).size;
        const legacyOrders = (state.detail.orders || []).filter(order => order.lineSource === 'CURRENT_ORDER').length;
        el('ganttNote').textContent = `显示 ${lineCount} 个产线分区、${activeGroups.length} 个资源行、${visible.length} 道已安排工序；当前筛选下未分配 ${unassigned.length} 道。`
            + (legacyOrders ? ` 旧版本中 ${legacyOrders} 个订单按当前销售订单产线回填，并非历史快照。` : '')
            + ' 任务条可点击查看详情。';
    }

    function renderUnassigned() {
        const tasks = state.detail.tasks.filter(task => (task.unassigned || !task.startAt || !task.endAt)
            && taskMatchesLine(task));
        el('unassignedCard').hidden = !tasks.length;
        el('unassignedBody').innerHTML = tasks.map(task => `<tr>
            <td class="order-number">${Aps.esc(task.orderKey)}</td>
            <td>${task.opIndex + 1}. ${Aps.esc(task.operationName)}</td>
            <td>${Aps.esc(task.operationGroup || '—')}</td>
            <td class="num">${task.orderQty}</td>
            <td>${task.standardMinutes} 分钟</td>
            <td>${Aps.pill('未排出', 'red')}</td>
        </tr>`).join('');
    }

    function renderComparison() {
        const comparison = state.comparison;
        el('comparisonCard').hidden = !comparison;
        if (!comparison) return;
        el('comparisonSub').textContent = (state.comparisonBase
            ? `当前版本 #${state.detail.run.id} 相对 #${state.comparisonBase}；只显示任务和订单结果差异。`
            : `当前版本 #${state.detail.run.id} 的比较结果。`)
            + (comparison.scopeFiltered ? ' 当前仅统计双方均可见且属于当前数据范围的任务和订单。' : '');
        el('comparisonBody').innerHTML = ScheduleUi.comparisonSummary(comparison);
    }

    function updateScenarioAction(run) {
        const allowed = canEdit() && globalScopeAllowed() && !run?.scopeFiltered;
        const button = el('scenarioBtn');
        if (!button) return;
        button.disabled = !allowed;
        button.title = allowed ? '在内存中调整订单或资源假设，试算后查看延期与变化；不会创建正式版本'
            : '全厂自动试算仅允许具有排产编辑权限的全厂数据范围账号操作';
    }

    function openScenario() {
        if (!canEdit()) {
            Aps.toast('当前账号没有试排权限', 'warn');
            return;
        }
        if (!globalScopeAllowed() || state.detail?.run.scopeFiltered) {
            Aps.toast('全厂自动试算仅允许全厂数据范围账号操作', 'warn');
            return;
        }
        ScheduleScenario.open({
            parentOptions: state.runs,
            selectedParentRunId: Number(el('runSelect').value) || null,
            onFormalPreview: openPreview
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
            parentOptions: state.runs,
            selectedParentRunId: state.detail?.run.id || null,
            onCreated: async detail => {
                if (!state.runs.some(run => run.id === detail.run.id)) state.runs.unshift(detail.run);
                await loadRuns();
                el('runSelect').value = String(detail.run.id);
                await loadRun(detail.run.id);
            }
        });
    }

    async function publishCurrent() {
        if (!state.detail) return;
        try {
            const updated = await ScheduleUi.publishRun(state.detail.run.id);
            if (updated) {
                state.detail = updated;
                await loadRuns();
                el('runSelect').value = String(updated.run.id);
                renderDetail();
            }
        } catch (error) {
            Aps.toast(error.message, 'warn');
        }
    }

    async function setBaselineCurrent() {
        if (!state.detail) return;
        try {
            const updated = await ScheduleUi.setBaseline(state.detail.run.id);
            state.detail = updated;
            await loadRuns();
            el('runSelect').value = String(updated.run.id);
            renderDetail();
        } catch (error) {
            Aps.toast(error.message, 'warn');
        }
    }

    function openCompare() {
        if (state.runs.length < 2 || !state.detail) return;
        const currentId = state.detail.run.id;
        const suggestedBase = state.detail.run.parentRunId
            || state.runs.find(run => run.baseline && run.id !== currentId)?.id
            || state.runs.find(run => run.id !== currentId)?.id;
        const options = selected => state.runs.map(run =>
            `<option value="${run.id}"${run.id === selected ? ' selected' : ''}>#${run.id} · ${Aps.fmtDateTime(run.createdAt)} · ${Aps.esc(run.status)}</option>`).join('');
        const content = Aps.openModal('比较两个排产版本', `<form id="compareForm"><div class="form-grid">
            <label class="form-field"><span class="form-label">基准版本（旧）</span><select class="select" name="baseRunId">${options(suggestedBase)}</select></label>
            <label class="form-field"><span class="form-label">当前版本（新）</span><select class="select" name="currentRunId">${options(currentId)}</select></label>
        </div><div class="form-hint preview-hint">对比开始时间、设备、人员以及订单完工/延期变化。选择相同版本会得到 0 变化。</div>
        <div class="form-error" data-form-error hidden></div></form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="compareForm">开始比较</button>`);
        content.querySelectorAll('[data-modal-close]').forEach(button => button.addEventListener('click', Aps.closeModal));
        const form = content.querySelector('#compareForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            const data = new FormData(form);
            const baseRunId = Number(data.get('baseRunId'));
            const currentRunId = Number(data.get('currentRunId'));
            const button = content.querySelector('[type="submit"]');
            Aps.setBusy(button, true, '比较中…');
            try {
                state.comparison = await Aps.api(`/api/schedule/compare?baseRunId=${baseRunId}&currentRunId=${currentRunId}`);
                state.comparisonBase = baseRunId;
                Aps.closeModal();
                renderComparison();
                el('comparisonCard').scrollIntoView({behavior: 'smooth', block: 'start'});
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(button, false);
            }
        });
    }

    function openValidation() {
        if (!state.detail) return;
        const runId = state.detail.run.id;
        const validation = state.detail.validation;
        let body;
        if (!validation) {
            body = state.detail.run.scopeFiltered
                ? Aps.emptyState('当前数据范围不返回全厂校验报告',
                    '校验报告包含全厂订单、资源和冲突信息。发布权限和完整报告仅对全厂数据范围账号开放；当前账号仍可查看授权范围内的任务。')
                : Aps.emptyState('该历史版本没有保存校验快照',
                    '新试排会在生成时保存工序、设备、人员、资格、班次、停机请假、多批次流转和外协的校验结果；历史版本保持原样，不按后来的主数据重新判定。请重新试排后再发布。');
        } else {
            const issues = validation.issues || [];
            const visible = issues.slice(0, 200);
            const rows = visible.map(issue => `<tr>
                <td>${issue.severity === 'ERROR' ? Aps.pill('冲突', 'red') : Aps.pill('提醒', 'amber')}</td>
                <td>${Aps.esc(issue.category || '—')}</td>
                <td class="order-number">${Aps.esc(issue.orderKey || '—')}</td>
                <td>${issue.opIndex >= 0 ? `第 ${issue.opIndex + 1} 道` : '订单级'}</td>
                <td>${Aps.esc(issue.resourceCode || '—')}</td>
                <td>${issue.startAt ? `${Aps.fmtDateTime(issue.startAt)}<br>→ ${Aps.fmtDateTime(issue.endAt)}` : '—'}</td>
                <td>${Aps.esc(issue.message || '')}</td>
            </tr>`).join('');
            body = `<div class="compare-grid">
                <div class="card compare-card"><div class="compare-label">硬冲突</div><div class="compare-values"><span class="${validation.errorCount ? 'compare-new' : ''}">${validation.errorCount}</span></div></div>
                <div class="card compare-card"><div class="compare-label">提醒（未排出 / 延期等）</div><div class="compare-values"><span class="compare-new">${validation.warningCount}</span></div></div>
                <div class="card compare-card"><div class="compare-label">任务总数</div><div class="compare-values"><span class="compare-new">${validation.taskCount}</span></div></div>
                <div class="card compare-card"><div class="compare-label">已分配任务</div><div class="compare-values"><span class="compare-new">${validation.assignedCount}</span></div></div>
            </div>
            <div class="form-hint preview-hint">校验在试排生成时完成并随版本保存，不会因后续修改设备、人员或班次而改写历史报告。硬冲突不能发布；存在未排出工序时需再次确认；无校验快照的历史版本需重新试排。</div>
            ${issues.length > visible.length ? `<div class="form-hint">仅显示前 200 条，完整记录仍保存在版本快照中；当前共 ${issues.length} 条。</div>` : ''}
            <div class="table-wrap"><table class="data-table">
                <thead><tr><th>级别</th><th>类别</th><th>生产编号</th><th>工序</th><th>资源</th><th>冲突时间</th><th>说明</th></tr></thead>
                <tbody>${rows || '<tr><td colspan="7" class="empty">未发现冲突或提醒</td></tr>'}</tbody>
            </table></div>`;
        }
        const modal = Aps.openModal(`排产校验报告 · 方案 #${runId}`, body,
            '<button class="btn primary" type="button" data-modal-close>关闭</button>');
        modal.querySelectorAll('[data-modal-close]').forEach(button =>
            button.addEventListener('click', Aps.closeModal));
    }

    function parseTime(value) {
        return new Date(value).getTime();
    }

    function startOfDay(date) {
        return new Date(date.getFullYear(), date.getMonth(), date.getDate());
    }

    function weekday(date) {
        return ['周日', '周一', '周二', '周三', '周四', '周五', '周六'][date.getDay()];
    }

    function groupColor(group) {
        const value = String(group || '').toLowerCase();
        if (/lathe|turn|车/.test(value)) return '#276da8';
        if (/qc|inspect|检验|钳|bench/.test(value)) return '#66508f';
        return '#b95512';
    }

    init();
})();
