(() => {
    'use strict';

    const CATEGORY_LABELS = {
        scheduling: ['排产策略', '交期排序、拆分、冻结和重排偏好'],
        readiness: ['齐套与准备', '下单后的物料、程序和准备期限'],
        workflow: ['审批与签收', '启用前请先确认审批人、自审和代办规则'],
        quality: ['质量门与附件', '首件检验和质量资料保留'],
        delivery: ['交付口径', '客户承诺交期与内部完工截止之间的缓冲'],
        board: ['车间看板', '电子看板刷新频率'],
        performance: ['规模与性能', '预留参数；当前尚未实现后台异步试排']
    };

    // 只描述当前代码的实际接入范围，避免“有开关就已生效”的误解。
    const INTEGRATION = {
        'scheduler.priority_policy': '已接入订单排序，默认 DUE_DATE 交期优先。CUSTOMER_LEVEL 按客户等级，URGENT_APPROVED 按 urgent_level；审批通过的急单会回写该字段，但直接维护的紧急等级也会参与，并非独立的“仅审批单”资格过滤。',
        'scheduler.allow_split': '已接入同生产批次、同工序的多机数量拆分；仅在剩余数量、交期、指定设备、未开工/未锁定等条件满足且单机预计无法按期完成时尝试，不是不同订单分别使用不同设备。',
        'scheduler.freeze_days': '已接入上一版任务的冻结时间窗。已开工、LOT/ORDER 锁定及窗口内任务作为锚点保留设备、人员和开始时间；0 只关闭时间窗，不取消已开工和锁定保护。资源或资格冲突会阻止重排。',
        'scheduler.min_change_preference': '已接入非冻结任务的原设备/人员/开始时间偏好；当前只对只有一段上一版任务的工序尝试保留，多段拆分任务不套用该偏好。',
        'scheduler.preparation_days': '已进入准备期限计算；齐套预警以预警中心实际结果为准。',
        'scheduler.changeover_enabled': '已接入试排；启用后同设备相邻任务准备族不同且 changeover_rule 有配置时按规则加时，默认关闭。',
        'quality.retention_years': '已用于质量附件最短保留期限。',
        'delivery.default_buffer_minutes': '已用于新订单默认交付缓冲；历史订单不自动追溯改写。',
        'approval.enabled': '已接通提交、审批/驳回、按产线签收和发布状态机；关闭时保留原有直接发布流程。启用前仍须确认实际审批人和职权。',
        'approval.sign_required': '审批通过后是否还需按产线主管签收；仅在 approval.enabled=true 且流程进入待签收状态时生效。',
        'approval.allow_self': '关闭时提交人不能批准自己的计划；开启也不会绕过审批权限、岗位包和个人 DENY。',
        'approval.admin_fallback': '仅在当前版本全部产线（签收为指定产线）不存在数据范围匹配的有效专用权限持有人时，才允许具有 schedule:publish 的账号按此开关代办；禁止自审时排除提交人，个人 DENY 优先。',
        'quality.first_article_gate': '由质量首件门读取；仅对工艺上标记需要首件检验的工序生效。',
        'quality.first_article_sla_minutes': '首件检验单创建后应在该分钟数内判定；PENDING 超时会在预警中心生成质量预警，0 表示不限制。',
        'quality.first_article_sla_block': '默认关闭（只预警）。开启后，超过 SLA 才判定 PASS 的首件无效，必须重新首件并在 SLA 内判合格才能批量报工。',
        'quality.iqc_sla_minutes': '来料检验应在该分钟数内判定（默认 480 即当天 8 小时）；PENDING 超时生成漏检/待检预警，0 表示不限制。',
        'quality.outsourcing_return_gate': '由外协回厂复检门读取；开启后外协单验收前必须存在 PASS 的回厂复检（或条件合格+让步接收）。',
        'board.refresh_seconds': '看板页面按该秒数自动刷新（最低 5 秒）。',
        'performance.async_order_threshold': '尚未接入：当前试排仍同步执行，没有后台任务、进度轮询或按该阈值自动分流；修改数值不会启用异步计算。',
        'scheduler.warning_days': '用于交期风险提示；以订单和预警页面的实际边界为准。',
        'scheduler.urgent_days': '用于临期/特急提示；不自动等同于已批准的急单。'
    };

    let settings = [];
    let dirty = new Set();

    const groupsEl = document.getElementById('settingGroups');
    const saveBtn = document.getElementById('saveBtn');

    function init() {
        document.getElementById('reloadBtn').addEventListener('click', load);
        saveBtn.addEventListener('click', save);
        groupsEl.addEventListener('input', event => {
            const input = event.target.closest('[data-setting-key]');
            if (!input) return;
            const key = input.dataset.settingKey;
            if (input.type === 'checkbox') {
                input.value = input.checked ? 'true' : 'false';
            }
            dirty.add(key);
            updateDirtyState();
        });
        Aps.whenUserReady().then(user => {
            if (user && Aps.hasPermission('settings:manage')) load();
        });
    }

    async function load() {
        dirty = new Set();
        saveBtn.disabled = true;
        groupsEl.innerHTML = '<div class="empty-state">正在读取设置…</div>';
        try {
            settings = await Aps.api('/api/settings');
            render();
        } catch (error) {
            groupsEl.innerHTML = `<div class="empty-state">${Aps.esc(error.message || '读取设置失败')}</div>`;
        }
    }

    function render() {
        const groups = new Map();
        settings.forEach(setting => {
            if (!groups.has(setting.category)) groups.set(setting.category, []);
            groups.get(setting.category).push(setting);
        });
        groupsEl.innerHTML = [...groups.entries()].map(([category, items]) => {
            const meta = CATEGORY_LABELS[category] || [category, '系统参数'];
            return `<section class="card settings-group">
                <div class="settings-group-head"><div><div class="settings-group-title">${Aps.esc(meta[0])}</div>
                    <div class="settings-group-sub">${Aps.esc(meta[1])}</div></div>
                    ${Aps.pill(`${items.length} 项`, 'gray')}</div>
                <div class="settings-list">${items.map(renderSetting).join('')}</div>
            </section>`;
        }).join('');
        updateDirtyState();
    }

    function renderSetting(setting) {
        const key = setting.key;
        const description = setting.description || '';
        let control;
        if (setting.valueType === 'BOOLEAN') {
            control = `<label class="check-item"><input type="checkbox" data-setting-key="${Aps.esc(key)}" ${setting.value === 'true' ? 'checked' : ''}>
                <span>${setting.value === 'true' ? '已开启' : '已关闭'}<small class="check-desc">${Aps.esc(setting.value)}</small></span></label>`;
        } else if (setting.valueType === 'STRING' && key === 'scheduler.priority_policy') {
            const policies = [
                ['DUE_DATE', '交期优先（默认）'],
                ['CUSTOMER_LEVEL', '客户等级优先（非默认，等级规则待现场确认）'],
                ['URGENT_APPROVED', '紧急等级优先（审批回写或手工维护的 urgent_level）'],
                ['COMBINED', '急单类型 + 客户等级组合（非默认）']
            ];
            control = `<select class="input setting-input" data-setting-key="${Aps.esc(key)}">
                ${policies.map(([value, label]) => `<option value="${value}"${value === setting.value ? ' selected' : ''}>${Aps.esc(label)}</option>`).join('')}
            </select>`;
        } else if (setting.valueType === 'NUMBER') {
            const pendingAsync = key === 'performance.async_order_threshold';
            control = `<input class="input setting-input" type="number" step="1" min="0" max="${key === 'quality.retention_years' ? 20 : pendingAsync ? 1000000 : 3650}"
                data-setting-key="${Aps.esc(key)}" value="${Aps.esc(setting.value)}"${pendingAsync ? ' disabled title="后台试排尚未接入，该数值暂不生效"' : ''}>`;
        } else {
            control = `<input class="input setting-input" type="text" maxlength="1024" data-setting-key="${Aps.esc(key)}" value="${Aps.esc(setting.value)}">`;
        }
        return `<div class="setting-item">
            <div><label class="permission-name" for="setting-${Aps.esc(key)}">${Aps.esc(settingName(key, description))}</label>
                <div class="setting-key">${Aps.esc(key)}</div>
                <div class="setting-desc">${Aps.esc(description)}</div>
                <div class="setting-effective">${Aps.esc(INTEGRATION[key] || '请结合覆盖矩阵和实际页面验证该参数的接入范围。')}</div>
            </div><div>${control}</div>
        </div>`;
    }

    function settingName(key, description) {
        const names = {
            'scheduler.priority_policy': '排产优先策略（默认交期优先）',
            'scheduler.warning_days': '交期预警天数',
            'scheduler.urgent_days': '临期/特急变色天数',
            'scheduler.preparation_days': '齐套准备期限',
            'scheduler.allow_split': '允许同批次同工序多机拆分',
            'scheduler.freeze_days': '冻结时间窗天数（0 不取消锁定保护）',
            'scheduler.min_change_preference': '最小改动偏好（单段上一版任务）',
            'scheduler.changeover_enabled': '启用换型/准备族切换加时',
            'approval.enabled': '启用计划审批与签收',
            'approval.sign_required': '审批后需要主管签收',
            'approval.allow_self': '允许提交人自审（仍受权限和 DENY 限制）',
            'approval.admin_fallback': '当前产线范围无专用审批/签收人时允许发布权账号代办',
            'quality.first_article_gate': '首件未通过禁止批量报工',
            'quality.first_article_sla_minutes': '首件检验 SLA 目标分钟数（0 不限制）',
            'quality.first_article_sla_block': '首件 SLA 超时硬阻断（关闭则只预警）',
            'quality.iqc_sla_minutes': '来料检验 IQC SLA 分钟数（0 不限制）',
            'quality.outsourcing_return_gate': '外协验收前强制回厂复检合格',
            'quality.retention_years': '质量附件最短保留年限',
            'delivery.default_buffer_minutes': '新订单默认交付缓冲（分钟）',
            'board.refresh_seconds': '看板自动刷新秒数',
            'performance.async_order_threshold': '大订单量后台试排阈值（未接入）'
        };
        return names[key] || key;
    }

    function updateDirtyState() {
        saveBtn.disabled = dirty.size === 0;
        saveBtn.textContent = dirty.size ? `保存 ${dirty.size} 项修改` : '保存设置';
    }

    async function save() {
        if (!dirty.size) return;
        const changes = {};
        dirty.forEach(key => {
            const input = groupsEl.querySelector(`[data-setting-key="${cssEscape(key)}"]`);
            if (input) changes[key] = input.type === 'checkbox' ? (input.checked ? 'true' : 'false') : input.value;
        });
        Aps.setBusy(saveBtn, true, '保存中…');
        try {
            settings = await Aps.api('/api/settings', {method: 'PUT', body: JSON.stringify(changes)});
            dirty = new Set();
            render();
            Aps.toast('设置已保存；后续计算使用新值，历史版本不会被自动改写', 'success');
        } catch (error) {
            Aps.toast(error.message || '保存设置失败', 'error');
        } finally {
            Aps.setBusy(saveBtn, false);
            updateDirtyState();
        }
    }

    function cssEscape(value) {
        if (window.CSS && typeof CSS.escape === 'function') return CSS.escape(value);
        return String(value).replace(/["\\]/g, '\\$&');
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init, {once: true});
    } else {
        init();
    }
})();
