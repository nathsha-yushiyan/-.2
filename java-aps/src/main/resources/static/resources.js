(() => {
    'use strict';

    const state = {
        directory: null,
        detail: null,
        rules: null,
        type: 'equipment',
        canManage: false,
        showInactive: false
    };
    const el = id => document.getElementById(id);

    async function load() {
        try {
            state.directory = await Aps.api(`/api/master/resources${state.canManage ? '?includeInactive=true' : ''}`);
        } catch (error) {
            Aps.toast(error.message, 'warn');
        }
        await loadRules();
        try {
            state.detail = await Aps.api('/api/schedule/runs/latest');
        } catch (error) {
            state.detail = null;
            if (error.status !== 404) Aps.toast(error.message, 'warn');
        }
        render();
    }

    function render() {
        const allEquipment = state.directory?.equipment || [];
        const allPeople = state.directory?.people || [];
        const equipment = allEquipment.filter(item => item.active);
        const people = allPeople.filter(item => item.active);
        const metrics = state.detail?.run?.metrics;
        el('resourceKpis').innerHTML = [
            ['可用设备', equipment.length, '台', `共 ${allEquipment.length} 台已建档；精度、尺寸和产线共同参与过滤`, 'capacity'],
            ['可用人员', people.length, '人', '人员资格、班组和证书统一维护', 'user'],
            ['高负荷设备', metrics?.bottleneckCount ?? '—', '台', '未来 3 天利用率 ≥ 85%', 'warning'],
            ['跨组替代任务', metrics?.altTasks ?? '—', '道', metrics ? `共 ${metrics.totalTasks} 道任务` : '生成试排后统计', 'compare']
        ].map(([label, value, unit, foot, icon]) => `<section class="card kpi">
            <div class="kpi-top"><span>${label}</span><span class="kpi-icon">${Aps.icon(icon)}</span></div>
            <div class="kpi-value">${value}<small>${unit}</small></div><div class="kpi-foot">${foot}</div>
        </section>`).join('');

        if (!state.detail) {
            el('loadRunContext').innerHTML = `<div class="run-banner empty-banner"><div><strong>尚无负荷快照</strong>
                <span>资源清单仍可查看；生成试排后显示设备与人员占用。</span></div>
                <button class="btn primary" id="resourcePreviewBtn" type="button">生成试排</button></div>`;
            el('resourcePreviewBtn').addEventListener('click', () => ScheduleUi.openPreviewDialog({onCreated: load}));
        } else {
            const run = state.detail.run;
            el('loadRunContext').innerHTML = `<div class="run-banner"><div class="run-banner-main">
                <div class="run-banner-title">负荷来自版本 #${run.id} ${Aps.runStatusPill(run.status)} ${run.baseline ? Aps.pill('基线', 'purple') : ''}</div>
                <div class="run-banner-sub">${Aps.fmtDateTime(run.createdAt)} · ${Aps.esc(run.note || '未填写说明')}</div>
            </div><div class="run-banner-actions"><a class="btn small" href="/gantt.html?run=${run.id}">在甘特图中查看</a></div></div>`;
        }
        renderTable();
    }

    function loadsFor(type) {
        const loads = type === 'equipment'
            ? state.detail?.run?.metrics?.machineLoads
            : state.detail?.run?.metrics?.peopleLoads;
        return new Map((loads || []).map(load => [load.code, load]));
    }

    function visible(rows) {
        return state.showInactive ? rows : rows.filter(row => row.active);
    }

    function safeColor(value) {
        return /^#[0-9a-fA-F]{6}$/.test(value || '') ? value : '#64748b';
    }

    function skillLevelOptions(current) {
        const levels = ['初级', '中级', '高级'];
        const values = current && !levels.includes(current) ? [...levels, current] : levels;
        return values.map(level => `<option value="${Aps.esc(level)}"${level === (current || '') ? ' selected' : ''}>${Aps.esc(level)}</option>`).join('');
    }

    function renderTable() {
        const type = state.type;
        const directory = state.directory;
        if (type === 'changeover') return renderChangeoverTable();
        let rows = [];
        if (type === 'lines') rows = visible(directory?.lines || []);
        if (type === 'equipment') rows = visible(directory?.equipment || []);
        if (type === 'people') rows = visible(directory?.people || []);
        if (type === 'groups') rows = visible(directory?.workGroups || []);
        const loads = loadsFor(type);
        const actionHead = state.canManage ? '<th class="row-actions-head">维护</th>' : '';
        const activeSuffix = state.showInactive ? '（含停用）' : '';
        el('createResourceBtn').textContent = type === 'lines' ? '新建产线'
            : type === 'equipment' ? '新建设备'
            : type === 'people' ? '新建人员' : '新建班组';
        if (type === 'lines') {
            el('resourceSub').textContent = `共 ${rows.length} 条产线${activeSuffix}；编号创建后不可改，名称、颜色和停用状态可随时维护`;
            el('resourceHead').innerHTML = `<tr><th>产线编号</th><th>产线名称</th><th>简称 / 标识色</th><th>说明</th><th>关联设备</th><th>状态</th>${actionHead}</tr>`;
        } else if (type === 'equipment') {
            el('resourceSub').textContent = `共 ${rows.length} 台设备${activeSuffix}；按当前版本未来 3 天占用排序`;
            el('resourceHead').innerHTML = `<tr><th>设备编号</th><th>名称 / 状态</th><th>设备组</th><th>规格 / 尺寸 / 精度</th><th>所属产线</th><th>效率与批量</th><th>排产分钟</th><th>3 天利用率</th>${actionHead}</tr>`;
        } else if (type === 'people') {
            el('resourceSub').textContent = `共 ${rows.length} 名人员${activeSuffix}；资格必须与工序设备匹配`;
            el('resourceHead').innerHTML = `<tr><th>人员编号</th><th>姓名 / 状态</th><th>技能 / 班组</th><th>证书与独立操作</th><th>可操作设备</th><th>资格数</th><th>排产分钟</th><th>3 天利用率</th>${actionHead}</tr>`;
        } else {
            el('resourceSub').textContent = `共 ${rows.length} 个班组${activeSuffix}；班组用于人员归属和小组产出统计`;
            el('resourceHead').innerHTML = `<tr><th>班组编号</th><th>班组名称</th><th>所属产线</th><th>状态</th>${actionHead}</tr>`;
        }

        const sorted = type === 'equipment' || type === 'people' ? [...rows].sort((a, b) =>
            (loads.get(b.code)?.utilization || 0) - (loads.get(a.code)?.utilization || 0)
            || a.code.localeCompare(b.code)) : rows;
        el('resourceBody').innerHTML = sorted.length ? sorted.map(resource => {
            const load = loads.get(resource.code);
            const percent = load ? Math.round(load.utilization * 100) : null;
            const level = percent >= 85 ? 'red' : percent >= 70 ? 'amber' : 'green';
            const utilization = percent == null ? '<span class="muted">待排产</span>' : `<div class="util-cell">
                <div class="mini-bar"><i class="${level}" style="width:${Math.min(100, percent)}%"></i></div>
                <span class="${percent >= 85 ? 'text-red' : ''}">${percent}%</span></div>`;
            const status = resource.active ? '' : ` ${Aps.pill('停用', 'gray')}`;
            let cells;
            let actions = '';
            if (state.canManage) {
                const editKey = type === 'lines' ? 'edit-line'
                    : type === 'equipment' ? 'edit-equipment'
                    : type === 'people' ? 'edit-person' : 'edit-group';
                actions = `<td><button class="btn small" type="button" data-${editKey}="${Aps.esc(resource.code)}">编辑</button></td>`;
            }
            if (type === 'lines') {
                const equipmentCount = (directory?.equipment || []).filter(item =>
                    (item.lineCodes || []).includes(resource.code)).length;
                cells = `<td><span class="machine-code">${Aps.esc(resource.code)}</span></td>
                    <td><strong>${Aps.esc(resource.name)}</strong></td>
                    <td><span class="line-name-cell"><i class="line-color-dot" style="background:${safeColor(resource.color)}"></i>${Aps.esc(resource.shortName || resource.name)}</span></td>
                    <td class="qualification-cell" title="${Aps.esc(resource.description || '')}">${Aps.esc(resource.description || '—')}</td>
                    <td class="num">${equipmentCount} 台</td>
                    <td>${Aps.pill(resource.active ? '启用' : '停用', resource.active ? 'green' : 'gray')}</td>`;
            } else if (type === 'equipment') {
                const efficiency = (resource.efficiencies || []).map(item =>
                    `${item.operationGroup} ${item.efficiency}× / ${item.batchCapacity}件`).join('；');
                cells = `<td><span class="machine-code">${Aps.esc(resource.code)}</span></td>
                   <td>${Aps.esc(resource.name || '—')}${status}</td>
                   <td>${Aps.pill(resource.machineGroup || '—', 'blue')}</td>
                   <td>${Aps.esc([resource.spec, resource.maxSize].filter(Boolean).join(' / ') || '—')}
                       <div class="scope-lines">精度等级 ${resource.precisionLevel ?? 0} · 并行 ${resource.parallelCapacity ?? 1} 件</div></td>
                   <td>${Aps.esc((resource.lineCodes || []).join(', ') || '—')}</td>
                   <td class="qualification-cell" title="${Aps.esc(efficiency)}">${Aps.esc(efficiency || '默认 1× / 1 件')}</td>
                   <td class="num">${load ? Aps.fmtNumber(load.scheduledMinutes) : '—'}</td><td>${utilization}</td>`;
            } else if (type === 'people') {
                const group = (directory?.workGroups || []).find(item => item.code === resource.groupCode);
                const certificate = [resource.certificateNo, resource.certificateValidUntil ? `有效期至 ${resource.certificateValidUntil}` : '']
                    .filter(Boolean).join(' / ');
                cells = `<td><span class="machine-code">${Aps.esc(resource.code)}</span></td>
                   <td>${Aps.esc(resource.name || '—')}${status}</td>
                   <td>${Aps.esc(resource.skillLevel || '—')}<div class="scope-lines">${Aps.esc(group?.name || resource.groupCode || '未分组')}</div></td>
                   <td>${Aps.esc(certificate || '未登记')}<div class="scope-lines">${resource.independentSince ? `可独立操作：${resource.independentSince}` : '未登记独立操作日期'}</div></td>
                   <td class="qualification-cell" title="${Aps.esc((resource.equipmentCodes || []).join(', '))}">${Aps.esc((resource.equipmentCodes || []).join(', ') || '—')}</td>
                   <td class="num">${(resource.equipmentCodes || []).length}</td>
                   <td class="num">${load ? Aps.fmtNumber(load.scheduledMinutes) : '—'}</td><td>${utilization}</td>`;
            } else {
                const line = (directory?.lines || []).find(item => item.code === resource.lineCode);
                cells = `<td><span class="machine-code">${Aps.esc(resource.code)}</span></td>
                    <td>${Aps.esc(resource.name)}</td>
                    <td>${Aps.esc(line?.name || resource.lineCode || '未限定产线')}</td>
                    <td>${Aps.pill(resource.active ? '启用' : '停用', resource.active ? 'green' : 'gray')}</td>`;
            }
            return `<tr>${cells}${actions}</tr>`;
        }).join('') : `<tr><td class="empty" colspan="${({lines: 6, groups: 4, people: 8, equipment: 8})[type] || 8}${state.canManage ? 1 : 0}">
            暂无${state.showInactive ? '' : '启用'}记录${state.canManage ? '，可点击右上角新建' : '，请联系计划员维护主数据'}</td></tr>`;
    }

    function renderChangeoverTable() {
        const allRules = state.rules || [];
        const rows = state.showInactive ? allRules : allRules.filter(rule => rule.active);
        el('createResourceBtn').textContent = '新建换型规则';
        el('resourceSub').textContent = `共 ${rows.length} 条换型规则${state.showInactive ? '（含停用）' : ''}；相邻任务准备族不同且启用换型计算时，按矩阵增加换型时间`;
        const actionHead = state.canManage ? '<th class="row-actions-head">维护</th>' : '';
        el('resourceHead').innerHTML = `<tr><th>原准备族</th><th>目标准备族</th><th>换型分钟数</th><th>状态</th>${actionHead}</tr>`;
        el('resourceBody').innerHTML = rows.length ? [...rows].sort((a, b) =>
            a.fromFamily.localeCompare(b.fromFamily) || a.toFamily.localeCompare(b.toFamily))
            .map(rule => `<tr>
                <td><span class="machine-code">${Aps.esc(rule.fromFamily)}</span></td>
                <td><span class="machine-code">${Aps.esc(rule.toFamily)}</span></td>
                <td class="num">${Aps.fmtNumber(rule.changeoverMinutes)}</td>
                <td>${Aps.pill(rule.active ? '启用' : '停用', rule.active ? 'green' : 'gray')}</td>
                ${state.canManage ? `<td><button class="btn small" type="button" data-edit-changeover="${rule.id}">编辑</button></td>` : ''}
            </tr>`).join('')
            : `<tr><td class="empty" colspan="4${state.canManage ? 1 : 0}">暂无${state.showInactive ? '' : '启用'}换型规则${state.canManage ? '，可点击右上角新建' : '，请联系计划员维护换型矩阵'}</td></tr>`;
    }

    function openChangeoverRuleEditor(rule) {
        const creating = !rule;
        const current = rule || {fromFamily: '', toFamily: '', changeoverMinutes: 30, active: true};
        const body = `
            <div data-form-error class="form-error" hidden></div>
            <form id="changeoverForm" autocomplete="off"><div class="form-grid">
                <label class="form-field"><span>原准备族 *</span><input class="input" name="fromFamily" value="${Aps.esc(current.fromFamily)}" ${creating ? '' : 'readonly'} required maxlength="64" placeholder="例如 钢件"></label>
                <label class="form-field"><span>目标准备族 *</span><input class="input" name="toFamily" value="${Aps.esc(current.toFamily)}" ${creating ? '' : 'readonly'} required maxlength="64" placeholder="例如 铝件"></label>
                <label class="form-field"><span>换型分钟数 *</span><input class="input" type="number" name="changeoverMinutes" min="0" max="100000" step="1" value="${current.changeoverMinutes}" required><small>同设备上一任务为原准备族、当前任务为目标准备族时占用的准备时间。</small></label>
                <label class="form-field"><span>状态</span><span class="check-item compact"><input type="checkbox" name="active" ${current.active ? 'checked' : ''}><span>启用（停用后排产不再使用该规则）</span></span></label>
            </div>
            ${creating ? '' : '<div class="form-hint">准备族组合不可修改；如需调整组合，请停用本规则后新建。</div>'}
            </form>`;
        const content = Aps.openModal(creating ? '新建换型规则' : `编辑换型规则 · ${current.fromFamily} → ${current.toFamily}`, body,
            `<button class="btn" type="button" data-modal-close>取消</button>
             <button class="btn primary" type="submit" form="changeoverForm">${creating ? '创建规则' : '保存规则'}</button>`);
        const form = content.querySelector('#changeoverForm');
        const url = creating ? '/api/master/changeover-rules' : `/api/master/changeover-rules/${current.id}`;
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            if (!form.reportValidity()) return;
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '保存中…');
            try {
                await Aps.api(url, {method: creating ? 'POST' : 'PUT', body: JSON.stringify({
                    fromFamily: form.elements.fromFamily.value.trim(),
                    toFamily: form.elements.toFamily.value.trim(),
                    changeoverMinutes: Number(form.elements.changeoverMinutes.value),
                    active: form.elements.active.checked
                })});
                Aps.closeModal();
                Aps.toast('换型规则已保存', 'success');
                await loadRules();
                renderTable();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    async function loadRules() {
        try {
            state.rules = await Aps.api(`/api/master/changeover-rules${state.canManage ? '?includeInactive=true' : ''}`);
        } catch (error) {
            state.rules = [];
            Aps.toast(error.message, 'warn');
        }
    }

    function openEquipmentEditor(equipment) {
        const creating = !equipment;
        const current = equipment || {
            code: '', name: '', machineGroup: '', spec: '', maxSize: '', precisionLevel: 0,
            parallelCapacity: 1, active: true, lineCodes: [], efficiencies: []
        };
        const selectedLines = new Set(current.lineCodes || []);
        const body = `
            <div data-form-error class="form-error" hidden></div>
            <form id="equipmentForm" autocomplete="off">
                <div class="form-grid">
                    <label class="form-field"><span>设备编号 *</span><input class="input" name="code" value="${Aps.esc(current.code)}" ${creating ? '' : 'readonly'} required minlength="2" maxlength="32" pattern="[A-Za-z0-9_.\\-]{2,32}"></label>
                    <label class="form-field"><span>设备名称 *</span><input class="input" name="name" value="${Aps.esc(current.name)}" required maxlength="64"></label>
                    <label class="form-field"><span>设备组 *</span><input class="input" name="machineGroup" value="${Aps.esc(current.machineGroup)}" required maxlength="32" placeholder="例如 MILL"></label>
                    <label class="form-field"><span>最大可加工尺寸 *</span><input class="input" name="maxSize" value="${Aps.esc(current.maxSize)}" required maxlength="128" placeholder="例如 600×500×400 mm"></label>
                    <label class="form-field"><span>规格型号</span><input class="input" name="spec" value="${Aps.esc(current.spec || '')}" maxlength="128"></label>
                    <label class="form-field"><span>最低可满足精度等级</span><input class="input" type="number" name="precisionLevel" min="0" max="20" step="1" value="${current.precisionLevel ?? 0}"><small>数值越大精度越高；工序最低精度为硬约束。</small></label>
                    <label class="form-field"><span>单次并行能力（件）</span><input class="input" type="number" name="parallelCapacity" min="1" max="100" step="1" value="${current.parallelCapacity ?? 1}"></label>
                    <label class="form-field"><span>状态</span><span class="check-item compact"><input type="checkbox" name="active" ${current.active ? 'checked' : ''}><span>启用并可参与排产</span></span></label>
                </div>
                <div class="form-section"><div class="form-section-title">所属产线</div>
                    <div class="check-grid">${(state.directory?.lines || []).map(line => `<label class="check-item compact">
                        <input type="checkbox" name="lineCodes" value="${Aps.esc(line.code)}" ${selectedLines.has(line.code) ? 'checked' : ''}>
                        <span>${Aps.esc(line.name)}<small class="check-desc">${Aps.esc(line.code)}</small></span></label>`).join('')}</div>
                </div>
                <div class="form-section"><div class="form-section-title">分工序组效率与批量能力</div>
                    <div class="form-hint">未配置的工序组按效率 1、单批 1 件计算。效率用于标准工时换算；这里不是客户等级或人员效率系数。</div>
                    <div id="efficiencyRows" class="efficiency-editor"></div>
                    <button class="btn small" id="addEfficiencyBtn" type="button">添加工序组</button>
                </div>
            </form>`;
        const content = Aps.openModal(creating ? '新建设备' : `编辑设备 · ${current.code}`, body,
            `<button class="btn" type="button" data-modal-close>取消</button>
             <button class="btn primary" type="submit" form="equipmentForm">${creating ? '创建设备' : '保存设备'}</button>`);
        const form = content.querySelector('#equipmentForm');
        const rows = content.querySelector('#efficiencyRows');
        const addRow = item => {
            const row = document.createElement('div');
            row.className = 'efficiency-row';
            row.innerHTML = `<input class="input" data-eff-group maxlength="32" placeholder="工序组，如 MILL" aria-label="工序组" value="${Aps.esc(item?.operationGroup || '')}">
                <input class="input" data-eff-value type="number" min="0.01" max="100" step="0.01" aria-label="效率" value="${item?.efficiency ?? 1}">
                <input class="input" data-eff-batch type="number" min="1" max="10000" step="1" aria-label="批量能力" value="${item?.batchCapacity ?? 1}">
                <button class="btn small ghost" type="button" data-remove-efficiency>删除</button>`;
            row.querySelector('[data-remove-efficiency]').addEventListener('click', () => row.remove());
            rows.appendChild(row);
        };
        (current.efficiencies || []).forEach(addRow);
        content.querySelector('#addEfficiencyBtn').addEventListener('click', () => addRow(null));
        bindSubmit(content, form, creating ? '/api/master/equipment' : `/api/master/equipment/${encodeURIComponent(current.code)}`,
            creating ? 'POST' : 'PUT', () => ({
                code: form.elements.code.value.trim(),
                name: form.elements.name.value.trim(),
                machineGroup: form.elements.machineGroup.value.trim(),
                spec: form.elements.spec.value.trim() || null,
                maxSize: form.elements.maxSize.value.trim(),
                precisionLevel: Number(form.elements.precisionLevel.value),
                parallelCapacity: Number(form.elements.parallelCapacity.value),
                active: form.elements.active.checked,
                lineCodes: checkedValues(form, 'lineCodes'),
                efficiencies: [...rows.querySelectorAll('.efficiency-row')].map(row => ({
                    operationGroup: row.querySelector('[data-eff-group]').value.trim(),
                    efficiency: Number(row.querySelector('[data-eff-value]').value),
                    batchCapacity: Number(row.querySelector('[data-eff-batch]').value)
                })).filter(item => item.operationGroup)
            }), '设备资料已保存');
    }

    function openPersonEditor(person) {
        const creating = !person;
        const current = person || {
            code: '', name: '', skillLevel: '', groupCode: '', certificateNo: '',
            certificateValidUntil: null, independentSince: null, active: true, equipmentCodes: []
        };
        const selected = new Set(current.equipmentCodes || []);
        const body = `
            <div data-form-error class="form-error" hidden></div>
            <form id="personForm" autocomplete="off">
                <div class="form-grid">
                    <label class="form-field"><span>人员编号 *</span><input class="input" name="code" value="${Aps.esc(current.code)}" ${creating ? '' : 'readonly'} required minlength="2" maxlength="32" pattern="[A-Za-z0-9_.\\-]{2,32}"></label>
                    <label class="form-field"><span>姓名 *</span><input class="input" name="name" value="${Aps.esc(current.name)}" required maxlength="64"></label>
                    <label class="form-field"><span>技能等级</span><select class="input" name="skillLevel"><option value="">未填写</option>${skillLevelOptions(current.skillLevel)}</select><small>仅作人员档案；不会自动换算排产效率或设备操作资格。</small></label>
                    <label class="form-field"><span>所属班组</span><select class="input" name="groupCode"><option value="">未分组</option>${(state.directory?.workGroups || []).map(group => `<option value="${Aps.esc(group.code)}"${group.code === current.groupCode ? ' selected' : ''}>${Aps.esc(group.name)}（${Aps.esc(group.code)}）</option>`).join('')}</select></label>
                    <label class="form-field"><span>证书编号</span><input class="input" name="certificateNo" value="${Aps.esc(current.certificateNo || '')}" maxlength="64"></label>
                    <label class="form-field"><span>证书有效期至</span><input class="input" type="date" name="certificateValidUntil" value="${Aps.esc(current.certificateValidUntil || '')}"></label>
                    <label class="form-field"><span>可独立操作日期</span><input class="input" type="date" name="independentSince" value="${Aps.esc(current.independentSince || '')}"></label>
                    <label class="form-field"><span>状态</span><span class="check-item compact"><input type="checkbox" name="active" ${current.active ? 'checked' : ''}><span>启用并可参与排产/报工</span></span></label>
                </div>
                <div class="form-section"><div class="form-section-title">具备操作资格的设备</div>
                    <div class="form-hint">排产同时占用设备和合格人员；操作员只能查看其本人有资格设备上的可报工任务。五轴等具体资格以企业确认为准，不在系统内按技能等级自动推断。</div>
                    <div class="check-grid qualification-grid">${(state.directory?.equipment || []).map(equipment => `<label class="check-item compact">
                        <input type="checkbox" name="equipmentCodes" value="${Aps.esc(equipment.code)}" ${selected.has(equipment.code) ? 'checked' : ''}>
                        <span>${Aps.esc(equipment.name)}<small class="check-desc">${Aps.esc(equipment.code)} · ${Aps.esc(equipment.machineGroup)}${equipment.active ? '' : ' · 停用'}</small></span></label>`).join('') || '<span class="muted">请先建设备档案</span>'}</div>
                </div>
            </form>`;
        const content = Aps.openModal(creating ? '新建人员' : `编辑人员 · ${current.code}`, body,
            `<button class="btn" type="button" data-modal-close>取消</button>
             <button class="btn primary" type="submit" form="personForm">${creating ? '创建人员' : '保存人员'}</button>`);
        const form = content.querySelector('#personForm');
        bindSubmit(content, form, creating ? '/api/master/people' : `/api/master/people/${encodeURIComponent(current.code)}`,
            creating ? 'POST' : 'PUT', () => ({
                code: form.elements.code.value.trim(),
                name: form.elements.name.value.trim(),
                skillLevel: form.elements.skillLevel.value.trim() || null,
                groupCode: form.elements.groupCode.value || null,
                certificateNo: form.elements.certificateNo.value.trim() || null,
                certificateValidUntil: form.elements.certificateValidUntil.value || null,
                independentSince: form.elements.independentSince.value || null,
                active: form.elements.active.checked,
                equipmentCodes: checkedValues(form, 'equipmentCodes')
            }), '人员与资格已保存');
    }

    function openLineEditor(line) {
        const creating = !line;
        const current = line || {code: '', name: '', shortName: '', description: '', color: '#2563eb', active: true};
        const body = `
            <div data-form-error class="form-error" hidden></div>
            <form id="lineForm" autocomplete="off"><div class="form-grid">
                <label class="form-field"><span>产线编号 *</span><input class="input" name="code" value="${Aps.esc(current.code)}" ${creating ? '' : 'readonly'} required minlength="2" maxlength="32" pattern="[A-Za-z0-9_.\\-]{2,32}" placeholder="例如 flex"><small>${creating ? '创建后不可修改；建议使用稳定的英文或数字编号。' : '编号已被订单、路线或权限引用，不可直接修改；停用后可新建替代产线。'}</small></label>
                <label class="form-field"><span>产线名称 *</span><input class="input" name="name" value="${Aps.esc(current.name)}" required maxlength="128" placeholder="例如 精密结构件柔性机加线"></label>
                <label class="form-field"><span>产线简称 *</span><input class="input" name="shortName" value="${Aps.esc(current.shortName)}" required maxlength="64" placeholder="用于甘特产线标题"></label>
                <label class="form-field"><span>标识颜色 *</span><span class="color-input-line"><input class="input color-input" type="color" name="color" value="${Aps.esc(safeColor(current.color))}"><span>用于甘特产线标题和筛选，不代表任务状态。</span></span></label>
                <label class="form-field form-field-wide"><span>产线说明</span><input class="input" name="description" value="${Aps.esc(current.description || '')}" maxlength="512" placeholder="主要产品、设备范围或调整说明"></label>
                <label class="form-field"><span>状态</span><span class="check-item compact"><input type="checkbox" name="active" ${current.active ? 'checked' : ''}><span>启用（停用后不出现在新订单/路线的默认选择中，历史记录仍保留）</span></span></label>
            </div></form>`;
        const content = Aps.openModal(creating ? '新建产线' : `编辑产线 · ${current.code}`, body,
            `<button class="btn" type="button" data-modal-close>取消</button>
             <button class="btn primary" type="submit" form="lineForm">${creating ? '创建产线' : '保存产线'}</button>`);
        const form = content.querySelector('#lineForm');
        bindSubmit(content, form, creating ? '/api/master/lines' : `/api/master/lines/${encodeURIComponent(current.code)}`,
            creating ? 'POST' : 'PUT', () => {
                const payload = {
                    name: form.elements.name.value.trim(),
                    shortName: form.elements.shortName.value.trim(),
                    description: form.elements.description.value.trim() || null,
                    color: form.elements.color.value,
                    active: form.elements.active.checked
                };
                if (creating) payload.code = form.elements.code.value.trim();
                return payload;
            }, '产线资料已保存');
    }

    function openGroupEditor(group) {
        const creating = !group;
        const current = group || {code: '', name: '', lineCode: '', active: true};
        const body = `
            <div data-form-error class="form-error" hidden></div>
            <form id="groupForm" autocomplete="off"><div class="form-grid">
                <label class="form-field"><span>班组编号 *</span><input class="input" name="code" value="${Aps.esc(current.code)}" ${creating ? '' : 'readonly'} required minlength="2" maxlength="32" pattern="[A-Za-z0-9_.\\-]{2,32}"></label>
                <label class="form-field"><span>班组名称 *</span><input class="input" name="name" value="${Aps.esc(current.name)}" required maxlength="128"></label>
                <label class="form-field"><span>所属产线</span><select class="input" name="lineCode"><option value="">不固定产线</option>${(state.directory?.lines || []).map(line => `<option value="${Aps.esc(line.code)}"${line.code === current.lineCode ? ' selected' : ''}>${Aps.esc(line.name)}</option>`).join('')}</select></label>
                <label class="form-field"><span>状态</span><span class="check-item compact"><input type="checkbox" name="active" ${current.active ? 'checked' : ''}><span>启用</span></span></label>
            </div></form>`;
        const content = Aps.openModal(creating ? '新建班组' : `编辑班组 · ${current.code}`, body,
            `<button class="btn" type="button" data-modal-close>取消</button>
             <button class="btn primary" type="submit" form="groupForm">${creating ? '创建班组' : '保存班组'}</button>`);
        const form = content.querySelector('#groupForm');
        bindSubmit(content, form, creating ? '/api/master/work-groups' : `/api/master/work-groups/${encodeURIComponent(current.code)}`,
            creating ? 'POST' : 'PUT', () => ({
                code: form.elements.code.value.trim(),
                name: form.elements.name.value.trim(),
                lineCode: form.elements.lineCode.value || null,
                active: form.elements.active.checked
            }), '班组已保存');
    }

    async function bindSubmit(content, form, url, method, payload, successMessage) {
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            if (!form.reportValidity()) return;
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '保存中…');
            try {
                state.directory = await Aps.api(url, {method, body: JSON.stringify(payload())});
                Aps.closeModal();
                Aps.toast(successMessage, 'success');
                render();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    function checkedValues(form, name) {
        return [...form.querySelectorAll(`input[name="${name}"]:checked`)].map(input => input.value);
    }

    el('resourceTabs').addEventListener('click', event => {
        const button = event.target.closest('[data-type]');
        if (!button) return;
        state.type = button.dataset.type;
        el('resourceTabs').querySelectorAll('.filter-tab').forEach(tab => tab.classList.toggle('active', tab === button));
        const url = new URL(location.href);
        url.searchParams.set('type', state.type);
        history.replaceState(null, '', url);
        renderTable();
    });
    el('resourceBody').addEventListener('click', event => {
        const line = event.target.closest('[data-edit-line]');
        const equipment = event.target.closest('[data-edit-equipment]');
        const person = event.target.closest('[data-edit-person]');
        const group = event.target.closest('[data-edit-group]');
        const changeover = event.target.closest('[data-edit-changeover]');
        if (line) openLineEditor(state.directory.lines.find(item => item.code === line.dataset.editLine));
        if (equipment) openEquipmentEditor(state.directory.equipment.find(item => item.code === equipment.dataset.editEquipment));
        if (person) openPersonEditor(state.directory.people.find(item => item.code === person.dataset.editPerson));
        if (group) openGroupEditor(state.directory.workGroups.find(item => item.code === group.dataset.editGroup));
        if (changeover) openChangeoverRuleEditor((state.rules || []).find(item => String(item.id) === changeover.dataset.editChangeover));
    });
    el('createResourceBtn').addEventListener('click', () => {
        if (state.type === 'lines') openLineEditor(null);
        else if (state.type === 'equipment') openEquipmentEditor(null);
        else if (state.type === 'people') openPersonEditor(null);
        else if (state.type === 'groups') openGroupEditor(null);
        else openChangeoverRuleEditor(null);
    });
    el('showInactive').addEventListener('change', event => {
        state.showInactive = event.target.checked;
        renderTable();
    });
    el('refreshBtn').addEventListener('click', load);

    Aps.whenUserReady().then(user => {
        state.canManage = Boolean(user && Aps.hasPermission('master:edit'));
        el('createResourceBtn').hidden = !state.canManage;
        el('inactiveToggleWrap').hidden = !state.canManage;

        const requestedType = new URLSearchParams(location.search).get('type');
        const requestedTab = requestedType && [...el('resourceTabs').querySelectorAll('[data-type]')]
            .find(tab => tab.dataset.type === requestedType);
        if (requestedTab) {
            state.type = requestedType;
            el('resourceTabs').querySelectorAll('.filter-tab').forEach(tab => tab.classList.toggle('active', tab === requestedTab));
        }
        load();
    });
})();
