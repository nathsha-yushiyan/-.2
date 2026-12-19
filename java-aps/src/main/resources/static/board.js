(() => {
    'use strict';

    const MODES = ['CURRENT_SHIFT', 'NEXT_SHIFT', 'TODAY', 'NEXT_24H', 'UPCOMING', 'CUSTOM'];
    const RISK = {
        CRITICAL: ['高风险', 'red'],
        HIGH: ['高风险', 'red'],
        OVERDUE: ['已逾期', 'red'],
        WARNING: ['需关注', 'amber'],
        MEDIUM: ['需关注', 'amber'],
        URGENT: ['紧急', 'amber'],
        LOW: ['低风险', 'blue'],
        NORMAL: ['正常', 'green']
    };
    const SIGNATURE_STATUS = {
        PENDING: ['待处理', 'amber'],
        REQUESTED: ['待处理', 'amber'],
        APPROVED: ['已批准', 'green'],
        SIGNED: ['已签收', 'green'],
        REJECTED: ['已驳回', 'red'],
        CANCELLED: ['已取消', 'gray']
    };
    const state = {data: null, loading: false, timer: null, lineOptionsReady: false};
    const el = {};

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        ['filterForm', 'filterLine', 'filterEquipment', 'filterMode', 'filterFrom', 'filterTo',
            'fromField', 'toField', 'autoRefresh', 'resetBtn', 'refreshBtn', 'printBtn',
            'boardMessage', 'boardMeta', 'boardStats', 'boardRows', 'resultSummary', 'signatureList']
            .forEach(id => el[id] = document.getElementById(id));

        const params = new URLSearchParams(location.search);
        if (params.get('lineCode')) el.filterLine.dataset.requested = params.get('lineCode');
        if (params.get('equipmentCode')) el.filterEquipment.value = params.get('equipmentCode');
        if (MODES.includes(params.get('mode'))) el.filterMode.value = params.get('mode');
        if (params.get('from')) el.filterFrom.value = Aps.toDateTimeInput(params.get('from'));
        if (params.get('to')) el.filterTo.value = Aps.toDateTimeInput(params.get('to'));

        el.filterMode.addEventListener('change', syncCustomFields);
        el.filterForm.addEventListener('submit', event => {
            event.preventDefault();
            load();
        });
        el.resetBtn.addEventListener('click', () => {
            delete el.filterLine.dataset.requested;
            el.filterEquipment.value = '';
            el.filterMode.value = 'UPCOMING';
            el.filterFrom.value = '';
            el.filterTo.value = '';
            if (el.filterLine.options.length) el.filterLine.value = '';
            syncCustomFields();
            load();
        });
        el.refreshBtn.addEventListener('click', () => load());
        el.printBtn.addEventListener('click', () => window.print());
        el.autoRefresh.addEventListener('change', scheduleAutoRefresh);
        document.addEventListener('visibilitychange', () => {
            if (!document.hidden) load({silent: true});
        });
        syncCustomFields();

        const user = await Aps.whenUserReady();
        if (!user) return;
        await load();
    }

    function syncCustomFields() {
        const custom = el.filterMode.value === 'CUSTOM';
        el.fromField.hidden = !custom;
        el.toField.hidden = !custom;
    }

    function query() {
        const params = new URLSearchParams({mode: el.filterMode.value});
        const lineCode = el.filterLine.value || el.filterLine.dataset.requested || '';
        if (lineCode) params.set('lineCode', lineCode);
        const equipment = el.filterEquipment.value.trim();
        if (equipment) params.set('equipmentCode', equipment);
        if (el.filterMode.value === 'CUSTOM') {
            if (!el.filterFrom.value || !el.filterTo.value) throw new Error('自定义时间窗必须同时填写开始和结束时间');
            if (el.filterTo.value <= el.filterFrom.value) throw new Error('结束时间必须晚于开始时间');
            params.set('from', el.filterFrom.value);
            params.set('to', el.filterTo.value);
        }
        return params;
    }

    async function load(options = {}) {
        if (state.loading) return;
        let params;
        try {
            params = query();
        } catch (error) {
            Aps.toast(error.message, 'warn');
            return;
        }
        state.loading = true;
        el.refreshBtn.disabled = true;
        try {
            const data = await Aps.api(`/api/board?${params}`);
            state.data = data;
            populateLines(data.lines || []);
            render(data);
            if (!options.silent) Aps.toast('看板已刷新', 'success');
        } catch (error) {
            el.boardMessage.hidden = false;
            el.boardMessage.textContent = error.message;
            if (!options.silent) Aps.toast(error.message, 'warn');
        } finally {
            state.loading = false;
            el.refreshBtn.disabled = false;
            scheduleAutoRefresh();
        }
    }

    function populateLines(lines) {
        const requested = el.filterLine.dataset.requested;
        if (state.lineOptionsReady) return;
        el.filterLine.innerHTML = '<option value="">全部可访问产线</option>' + lines.map(line =>
            `<option value="${Aps.esc(line.code)}">${Aps.esc(line.name || line.code)} · ${Aps.esc(line.code)}</option>`).join('');
        if (requested && lines.some(line => line.code === requested)) el.filterLine.value = requested;
        delete el.filterLine.dataset.requested;
        state.lineOptionsReady = true;
    }

    function render(data) {
        const window = data.window || {};
        const messages = [data.message, window.message,
            window.configured === false ? '当前时间窗未配置完整班次，请改用今天、未来 24 小时或自定义时间范围。' : '']
            .filter(Boolean);
        el.boardMessage.hidden = !messages.length;
        el.boardMessage.textContent = [...new Set(messages)].join(' ');

        const run = data.run;
        el.boardMeta.innerHTML = `
            <span>发布版本：<b>${run ? `#${run.id}` : '无'}</b></span>
            <span>状态：<b>${run ? Aps.esc(run.flowStatus || run.status || '—') : '尚未发布'}</b></span>
            <span>发布时间：<b>${run ? Aps.fmtDateTime(run.publishedAt) : '—'}</b></span>
            <span>时间窗：<b>${Aps.esc(window.label || window.mode || '—')}</b></span>
            <span>${Aps.fmtDateTime(window.from)} 至 ${Aps.fmtDateTime(window.to)}</span>
            <span>服务器时间：<b>${Aps.fmtDateTime(data.serverTime)}</b></span>
            <span>${data.readOnly ? '只读看板，不提供签收写入' : ''}</span>`;

        const summary = data.summary || {};
        const stats = [
            ['任务数', summary.taskCount, `分配数量 ${Aps.fmtNumber(summary.totalAllocatedQty)} 件`],
            ['生产中', summary.runningCount, '已开始且未完工'],
            ['待生产', summary.plannedCount, '已计划尚未开始'],
            ['已完成', summary.completedCount, '本时间窗内已完成任务'],
            ['需关注', summary.attentionCount, '延期、冻结或其他提示'],
            ['未分配人员', summary.unassignedCount, '需现场协调人员']
        ];
        el.boardStats.innerHTML = stats.map(([label, value, foot]) =>
            `<article class="card ops-stat"><div class="label">${Aps.esc(label)}</div>
             <div class="value">${Aps.fmtNumber(value)}</div><div class="foot">${Aps.esc(foot)}</div></article>`).join('');

        const tasks = data.tasks || [];
        el.resultSummary.textContent = `${tasks.length} 个任务；每 ${data.refreshSeconds || 60} 秒可自动刷新；打印内容为当前筛选结果。`;
        if (!tasks.length) {
            el.boardRows.innerHTML = `<tr><td colspan="9" class="empty">${Aps.esc(data.message || window.message || '当前时间窗没有已发布任务。')}</td></tr>`;
        } else {
            el.boardRows.innerHTML = tasks.map(task => {
                const risk = RISK[task.riskLevel] || [task.riskLevel || '未评级', 'gray'];
                const notices = [...(task.notices || [])];
                if (task.frozen) notices.unshift('冻结 / 锁定');
                if (task.unassigned) notices.unshift('未分配人员');
                if (task.alternative) notices.push('使用替代设备');
                const noticeHtml = notices.length
                    ? `<ul class="ops-risk-list">${notices.map(note => `<li>${Aps.esc(note)}</li>`).join('')}</ul>`
                    : '<span class="ops-sub">无额外提示</span>';
                const inspection = task.incomingInspectionRequired
                    ? (task.incomingInspectionCompletedAt ? '来料检已完成' : '来料检待完成')
                    : '无需来料检';
                return `<tr>
                    <td><b>${Aps.fmtDateTime(task.startAt)}</b><div class="ops-sub">至 ${Aps.fmtDateTime(task.endAt)}</div>
                        ${task.actualStartAt ? `<div class="ops-sub">实际开工 ${Aps.fmtDateTime(task.actualStartAt)}</div>` : ''}</td>
                    <td><b>${Aps.esc(task.productionNo || `订单 #${task.orderId}`)}</b>
                        <div class="ops-sub">${Aps.esc(task.customerOrderNo || '')}</div>
                        <div class="ops-sub">${Aps.esc(task.productName || '')}</div></td>
                    <td>${Aps.esc(task.lineName || task.lineCode || '—')}
                        <div class="ops-sub">${Aps.esc(task.lineCode || '')}</div>
                        <div class="ops-sub">${Aps.esc(task.equipmentName || task.equipmentCode || '未指定设备')}</div>
                        <div class="ops-sub">${Aps.esc(task.equipmentCode || '')}</div></td>
                    <td>${Aps.esc(task.operationSeq)}. ${Aps.esc(task.operationName || task.orderOperationId)}
                        <div class="ops-sub">${Aps.esc(task.lotNo || '')}${task.splitNo ? ` · 拆分 ${task.splitNo}` : ''}</div></td>
                    <td>${Aps.esc(task.personName || task.personCode || '未分配')}
                        <div class="ops-sub">${Aps.esc(task.personCode || '')}</div></td>
                    <td><b>${Aps.fmtNumber(task.allocatedQty)}</b> / ${Aps.fmtNumber(task.orderQty)} 件
                        <div class="ops-sub">工序计划 ${Aps.fmtNumber(task.operationPlannedQty)}</div>
                        <div class="ops-sub">合格 ${Aps.fmtNumber(task.completedQty)} · 报废 ${Aps.fmtNumber(task.scrapQty)}</div></td>
                    <td>${Aps.pill(task.taskStatusLabel || task.taskStatus || task.operationStatus || '未知', 'blue')}
                        <div class="ops-sub">${Aps.esc(task.operationStatus || '')}</div></td>
                    <td>${Aps.pill(risk[0], risk[1])}${noticeHtml}</td>
                    <td>交期 ${Aps.fmtDateTime(task.dueAt)}
                        <div class="ops-sub">${task.materialReady ? '物料齐' : '物料未齐'} · ${task.programReady ? '程序齐' : '程序未齐'}</div>
                        <div class="ops-sub">${inspection}</div></td>
                </tr>`;
            }).join('');
        }
        renderSignatures(data.signatures || []);
    }

    function renderSignatures(signatures) {
        if (!signatures.length) {
            el.signatureList.innerHTML = '<div class="empty">当前版本没有可显示的审批 / 签收记录，或记录不在你的产线范围内。</div>';
            return;
        }
        el.signatureList.innerHTML = `<div class="ops-signature-grid" style="padding:16px 20px">${signatures.map(signature => {
            const status = SIGNATURE_STATUS[signature.status] || [signature.status || '未知', 'gray'];
            return `<article class="ops-signature">
                <div class="head"><b>${Aps.esc(signature.node || `节点 #${signature.id}`)}</b>${Aps.pill(status[0], status[1])}</div>
                <div class="meta">产线：${Aps.esc(signature.lineCode || '全厂')}</div>
                <div class="meta">处理人：${Aps.esc(signature.actedByName || '尚未处理')}</div>
                <div class="meta">请求 ${Aps.fmtDateTime(signature.requestedAt)} · 处理 ${Aps.fmtDateTime(signature.actedAt)}</div>
            </article>`;
        }).join('')}</div>`;
    }

    function scheduleAutoRefresh() {
        clearInterval(state.timer);
        if (!el.autoRefresh.checked) return;
        const seconds = Math.max(5, Number(state.data?.refreshSeconds) || 60);
        state.timer = setInterval(() => {
            if (!document.hidden) load({silent: true});
        }, seconds * 1000);
    }
})();
