(() => {
    'use strict';

    const FIELD_LABELS = {
        code: '编码', name: '名称', machineGroup: '设备组', spec: '规格型号', maxSize: '最大尺寸',
        lineCodes: '产线关系', skillLevel: '技能等级', equipmentCodes: '设备资格',
        productionNo: '生产编号', customerOrderNo: '客户订单号', productName: '产品/零件名称',
        qty: '数量', remainingQty: '未完成数量', completedQty: '已完成数量', dueAt: '要求交期',
        sizeCode: '工件尺寸', routeCode: '工艺路线', lineCode: '产线', drawingNo: '图号',
        readyAt: '可开工时间', materialReady: '物料就绪', programReady: '程序就绪',
        plannedStartAt: '历史计划开始', plannedEndAt: '历史计划结束',
        seqNo: '工序序号', operationName: '工序内容', operationGroup: '工序组',
        setupMinutes: '准备工时（分钟）', unitMinutes: '单件工时（分钟）', equipmentCode: '加工机台',
        marking: '导入标记'
    };

    const state = {
        type: 'EQUIPMENT',
        batch: null,
        mappings: []
    };

    const el = {};

    function init() {
        [
            'importType', 'importFile', 'templateLink', 'savedMapping', 'applyMappingBtn',
            'mappingJson', 'saveMappingBtn', 'importForm', 'previewBtn', 'previewError',
            'resultCard', 'batchTitle', 'fileMeta', 'summary', 'globalWarnings',
            'availableHeaders', 'fieldMappingBody', 'commitBtn', 'errorsCsvBtn', 'commitError',
            'rowBody', 'rowFootnote', 'errorsOnly', 'refreshBatchBtn'
        ].forEach(id => {
            el[id] = document.getElementById(id);
        });

        const requestedType = new URLSearchParams(location.search).get('type');
        if (requestedType && [...el.importType.options].some(option => option.value === requestedType)) {
            state.type = requestedType;
            el.importType.value = requestedType;
            el.templateLink.href = `/api/imports/templates/${requestedType}`;
        }

        el.importType.addEventListener('change', () => {
            state.type = el.importType.value;
            el.templateLink.href = `/api/imports/templates/${state.type}`;
            state.batch = null;
            el.resultCard.hidden = true;
            el.mappingJson.value = '';
            el.errorsOnly.checked = false;
            clearError(el.previewError);
            loadMappings();
        });
        el.importForm.addEventListener('submit', preview);
        el.applyMappingBtn.addEventListener('click', applySavedMapping);
        el.saveMappingBtn.addEventListener('click', openSaveMapping);
        el.commitBtn.addEventListener('click', confirmCommit);
        el.refreshBatchBtn.addEventListener('click', () => loadBatch(false));
        el.errorsOnly.addEventListener('change', () => loadBatch(false));
        el.rowBody.addEventListener('click', event => {
            const button = event.target.closest('[data-raw-row]');
            if (!button || !state.batch) return;
            const row = state.batch.rows[Number(button.dataset.rawRow)];
            if (row) openRawModal(row);
        });
        loadMappings();
    }

    async function loadMappings() {
        el.savedMapping.innerHTML = '<option value="">选择映射</option>';
        try {
            state.mappings = await Aps.api(`/api/imports/mappings?type=${encodeURIComponent(state.type)}`);
            state.mappings.forEach(mapping => {
                const option = document.createElement('option');
                option.value = String(mapping.id);
                option.textContent = mapping.name;
                el.savedMapping.appendChild(option);
            });
        } catch (error) {
            Aps.toast(error.message || '读取已保存映射失败', 'error');
        }
    }

    function applySavedMapping() {
        const id = Number(el.savedMapping.value);
        const mapping = state.mappings.find(item => item.id === id);
        if (!mapping) {
            Aps.toast('请先选择一个已保存映射');
            return;
        }
        el.mappingJson.value = JSON.stringify(mapping.mappingJson, null, 2);
        Aps.toast('已填入映射，重新上传预览后生效');
    }

    async function preview(event) {
        event.preventDefault();
        clearError(el.previewError);
        if (!el.importFile.files.length) {
            showError(el.previewError, new Error('请选择要上传的文件'));
            return;
        }
        const mappingText = el.mappingJson.value.trim();
        if (mappingText) {
            try {
                JSON.parse(mappingText);
            } catch (error) {
                showError(el.previewError, new Error('mappingJson 不是有效 JSON'));
                return;
            }
        }
        const body = new FormData();
        body.append('file', el.importFile.files[0]);
        body.append('importType', state.type);
        if (mappingText) body.append('mappingJson', mappingText);

        Aps.setBusy(el.previewBtn, true, '解析中…');
        try {
            const data = await Aps.api('/api/imports/preview', {method: 'POST', body});
            el.errorsOnly.checked = false;
            state.batch = normalizePreview(data);
            el.resultCard.hidden = false;
            render();
            el.resultCard.scrollIntoView({behavior: 'smooth', block: 'start'});
            Aps.toast(`预览完成：${data.validRows} 行有效，${data.failedRows} 行失败`,
                data.failedRows ? 'error' : 'success');
        } catch (error) {
            showError(el.previewError, error);
        } finally {
            Aps.setBusy(el.previewBtn, false);
        }
    }

    function normalizePreview(data) {
        return {
            batchId: data.batchId,
            importType: data.importType,
            originalFilename: data.originalFilename,
            fileKind: data.fileKind,
            fileSha256: data.fileSha256,
            status: data.status,
            totalRows: data.totalRows,
            validRows: data.validRows,
            failedRows: data.failedRows,
            committedRows: data.committedRows,
            availableHeaders: data.availableHeaders || [],
            fieldSources: data.fieldSources || {},
            warnings: data.warnings || [],
            rows: data.rows || []
        };
    }

    async function loadBatch(notify) {
        if (!state.batch) return;
        try {
            const params = new URLSearchParams({
                errorsOnly: String(el.errorsOnly.checked),
                limit: '500',
                offset: '0'
            });
            const data = await Aps.api(`/api/imports/${state.batch.batchId}?${params}`);
            const mapping = data.batch.mapping || {};
            state.batch = {
                ...state.batch,
                ...data.batch,
                batchId: data.batch.id,
                availableHeaders: mapping.availableHeaders || state.batch.availableHeaders,
                fieldSources: mapping.fields || state.batch.fieldSources,
                warnings: mapping.warnings || state.batch.warnings,
                rows: data.rows
            };
            render();
            if (notify) Aps.toast('已刷新');
        } catch (error) {
            Aps.toast(error.message || '读取批次失败', 'error');
        }
    }

    function render() {
        const batch = state.batch;
        if (!batch) return;
        el.resultCard.hidden = false;
        el.batchTitle.textContent = `批次 #${batch.batchId} · ${batch.importType || state.type}`;
        el.fileMeta.textContent = [
            batch.originalFilename || '已上传文件',
            batch.fileKind ? `识别为 ${batch.fileKind}` : '',
            batch.fileSha256 ? `SHA-256: ${batch.fileSha256}` : ''
        ].filter(Boolean).join(' · ');
        el.summary.innerHTML = `
            ${stat('总行数', batch.totalRows, '')}
            ${stat('有效', batch.validRows, 'good')}
            ${stat('失败', batch.failedRows, 'bad')}
            ${stat('已提交', batch.committedRows, '')}`;

        const warnings = [...(batch.warnings || [])];
        if (batch.status === 'COMMITTED') warnings.push('该批次已提交；再次调用提交接口会返回原提交数量，不会重复写入。');
        if (batch.failedRows > 0) warnings.push('存在失败行，提交按钮已禁用。请修正原文件或映射后重新预览；本批次不会写入业务表。');
        el.globalWarnings.hidden = warnings.length === 0;
        el.globalWarnings.innerHTML = warnings.map(warning => `<div>• ${Aps.esc(warning)}</div>`).join('');

        el.availableHeaders.innerHTML = (batch.availableHeaders || []).length
            ? batch.availableHeaders.map(header => `<span class="header-chip">${Aps.esc(header)}</span>`).join('')
            : '<span class="import-hint">未读取到表头</span>';
        const fields = Object.entries(batch.fieldSources || {});
        el.fieldMappingBody.innerHTML = fields.length
            ? fields.map(([field, header]) => `<tr><td>${Aps.esc(FIELD_LABELS[field] || field)}<br><span class="import-hint">${Aps.esc(field)}</span></td><td>${Aps.esc(header)}</td></tr>`).join('')
            : '<tr><td colspan="2" class="import-empty">尚未识别标准字段；原始列仍保存在 rawJson 中</td></tr>';

        el.errorsCsvBtn.href = `/api/imports/${batch.batchId}/errors.csv`;
        const committed = batch.status === 'COMMITTED';
        el.commitBtn.disabled = committed || batch.failedRows > 0;
        el.commitBtn.textContent = committed ? '已提交' : '确认整批提交';
        el.commitBtn.title = batch.failedRows > 0 ? '请先修正失败行并重新预览' : '';
        clearError(el.commitError);
        renderRows(batch.rows || []);
        el.rowFootnote.textContent = el.errorsOnly.checked
            ? '当前显示符合筛选的前 500 行；错误 CSV 包含本批次全部失败行。'
            : '预览接口返回前 50 行；刷新后最多显示 500 行。错误 CSV 始终导出全部失败行。';
    }

    function stat(label, value, className) {
        return `<div class="import-stat ${className}"><strong>${Aps.esc(value ?? 0)}</strong><span>${Aps.esc(label)}</span></div>`;
    }

    function renderRows(rows) {
        if (!rows.length) {
            el.rowBody.innerHTML = '<tr><td colspan="5" class="import-empty">当前筛选下没有数据行</td></tr>';
            return;
        }
        el.rowBody.innerHTML = rows.map((row, index) => {
            const location = `${Aps.esc(row.sheetName || '')}<br>第 ${Aps.esc(row.rowNumber)} 行`;
            const status = row.committed
                ? Aps.pill('已提交', 'green')
                : row.valid ? Aps.pill('有效', 'blue') : Aps.pill('失败', 'red');
            const key = `${Aps.esc(row.entityKey || '—')}<br>${status}<br><span class="import-hint">${Aps.esc(row.action || '')}</span>`;
            const normalized = Object.entries(row.normalized || {}).map(([field, value]) =>
                `<dt>${Aps.esc(FIELD_LABELS[field] || field)}</dt><dd>${Aps.esc(formatValue(value))}</dd>`).join('');
            const warnings = (row.warnings || []).map(warning =>
                `<div class="import-row-warning">⚠ ${Aps.esc(warning)}</div>`).join('');
            const error = row.errorMessage
                ? `<div class="import-row-error">${Aps.esc(row.errorMessage)}</div>`
                : '<span class="import-hint">—</span>';
            return `<tr>
                <td>${location}</td><td>${key}</td>
                <td><dl class="import-kv">${normalized || '<span class="import-hint">无规范化值</span>'}</dl>${warnings}</td>
                <td>${error}</td>
                <td><button class="btn small row-detail-btn" type="button" data-raw-row="${index}">rawJson</button></td>
            </tr>`;
        }).join('');
    }

    function formatValue(value) {
        if (Array.isArray(value)) return value.join('、');
        if (value && typeof value === 'object') return JSON.stringify(value);
        if (typeof value === 'boolean') return value ? '是' : '否';
        return value == null || value === '' ? '—' : String(value);
    }

    function openRawModal(row) {
        Aps.openModal(`原始数据 · 第 ${row.rowNumber} 行`, `
            <p class="import-hint">未识别列及原始单元格值均保留于此；日期可能已转换为 ISO 格式。</p>
            <pre class="raw-preview">${Aps.esc(JSON.stringify(row.raw || {}, null, 2))}</pre>`, `
            <button class="btn primary" type="button" data-modal-close>关闭</button>`);
    }

    function confirmCommit() {
        const batch = state.batch;
        if (!batch || batch.failedRows > 0 || batch.status === 'COMMITTED') return;
        const content = Aps.openModal('确认整批提交', `
            <div class="snapshot-notice"><svg class="icon"><use href="#i-warning"/></svg>
                <span>即将提交批次 <strong>#${Aps.esc(batch.batchId)}</strong> 的
                <strong>${Aps.esc(batch.validRows)}</strong> 行有效数据。设备/人员/工艺按业务键 upsert，WIP 调用现有订单创建与工序快照逻辑。</span></div>
            <p class="import-hint">提交期间任一行失败，整个事务回滚。WIP 正式订单按总数量创建且工序进度从 0 开始，未完成/已完成数量不会被伪造成报工；历史计划只确认归档到导入批次，不创建正式订单或排产任务。</p>
            <div class="form-error" data-form-error hidden></div>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" id="confirmCommitBtn" type="button">确认提交</button>`);
        const button = content.querySelector('#confirmCommitBtn');
        button.addEventListener('click', async () => {
            Aps.clearFormErrors(content);
            Aps.setBusy(button, true, '提交中…');
            try {
                const result = await Aps.api(`/api/imports/${batch.batchId}/commit`, {method: 'POST'});
                Aps.closeModal();
                Aps.toast(`提交完成，共 ${result.committedRows} 行${result.idempotent ? '（幂等返回）' : ''}`, 'success');
                await loadBatch(false);
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(button, false);
            }
        });
    }

    function openSaveMapping() {
        let mapping;
        try {
            mapping = currentMappingForSave();
        } catch (error) {
            Aps.toast(error.message, 'error');
            return;
        }
        const content = Aps.openModal('保存字段映射', `
            <form id="mappingSaveForm">
                <label class="form-field"><span>映射名称</span>
                    <input class="input" name="name" maxlength="128" required placeholder="例如：车间设备清单常用表头">
                </label>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="mappingSaveForm">保存</button>`);
        const form = content.querySelector('#mappingSaveForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            const name = new FormData(form).get('name');
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '保存中…');
            try {
                await Aps.api('/api/imports/mappings', {
                    method: 'POST',
                    body: JSON.stringify({importType: state.type, name, mappingJson: mapping})
                });
                Aps.closeModal();
                Aps.toast('映射已保存', 'success');
                await loadMappings();
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(submit, false);
            }
        });
    }

    function currentMappingForSave() {
        const text = el.mappingJson.value.trim();
        if (text) {
            const parsed = JSON.parse(text);
            if (state.batch?.availableHeaders?.length && !parsed.availableHeaders) {
                parsed.availableHeaders = state.batch.availableHeaders;
            }
            return parsed;
        }
        if (state.batch?.fieldSources && Object.keys(state.batch.fieldSources).length) {
            return {
                fields: state.batch.fieldSources,
                availableHeaders: state.batch.availableHeaders || []
            };
        }
        throw new Error('请先填写映射或成功预览一次');
    }

    function showError(node, error) {
        if (!node) return;
        node.hidden = false;
        node.textContent = error.message || '操作失败，请稍后重试';
    }

    function clearError(node) {
        if (!node) return;
        node.hidden = true;
        node.textContent = '';
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init, {once: true});
    } else {
        init();
    }
})();
