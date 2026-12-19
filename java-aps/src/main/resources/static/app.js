(() => {
    'use strict';

    const GROUP_LABELS = {
        three: '三轴', four: '四轴', five: '五轴', long: '长桁',
        large: '龙门', lathe: '车铣复合', qc: '质检'
    };
    const STATUS = {
        OPEN: {label: '待处理', className: 'blue'},
        IN_PROGRESS: {label: '进行中', className: 'amber'},
        COMPLETED: {label: '已完成', className: 'green'},
        CANCELLED: {label: '已取消', className: 'gray'}
    };
    const OP_STATUS = {
        PENDING: '待加工', IN_PROGRESS: '加工中', COMPLETED: '已完成'
    };
    const SIZE_LABELS = {small: '小型', medium: '中型', long: '长件'};
    const REVIEW_DECISIONS = {
        CONTINUE_REPLAN: '继续生产并重排',
        FINISH_REPORTING: '已加工/待报工，先补齐清尾',
        RESOLVE_READINESS: '先处理物料、程序或检验',
        REQUEST_DUE_CHANGE: '客户沟通后发起延期审批',
        CAPACITY_ACTION: '协调产能、替代线、加班或外协',
        CUSTOMER_CANCEL: '客户确认取消，另行执行取消',
        FOLLOW_UP: '已核查，待进一步跟进'
    };
    const REVIEW_GUIDE = {
        CONTINUE_REPLAN: '仍需生产，结合最新实际进度重新试排；不会删除旧计划。',
        FINISH_REPORTING: '实物已加工或接近完成，先核对合格数量、末道报工和检验，再决定是否清尾。',
        RESOLVE_READINESS: '缺料、程序或检验尚未解决，先明确责任人和完成时间。',
        REQUEST_DUE_CHANGE: '客户已同意或需要协商新交期；发起审批，批准后才更新客户交期和内部截止。',
        CAPACITY_ACTION: '内部产能或路线冲突明显，需要协调替代线、加班、外协或其他产能措施。',
        CUSTOMER_CANCEL: '只有客户明确确认取消时才使用；保存结论后仍需单独填写原因并确认取消。',
        FOLLOW_UP: '已完成一次核查，但还需等待客户、现场或相关责任人反馈。'
    };

    const state = {
        page: 1,
        size: 20,
        status: '',
        overdue: false,
        keyword: '',
        total: 0,
        pages: 1,
        items: [],
        lines: [],
        routes: [],
        masterLoaded: false,
        requestSeq: 0
    };

    const el = {};
    let searchTimer = null;

    document.addEventListener('DOMContentLoaded', init);

    function init() {
        cacheElements();
        bindEvents();
        const today = new Intl.DateTimeFormat('zh-CN', {
            month: 'long', day: 'numeric', weekday: 'short'
        }).format(new Date());
        el.todayLabel.textContent = `${today} · 数据统一保存`;
        const params = new URLSearchParams(window.location.search);
        if (params.get('overdue') === '1') {
            state.overdue = true;
            document.getElementById('overdueOnly').checked = true;
        }
        loadOrders();
        if (params.get('new') === '1') {
            openCreateForm();
            window.history.replaceState({}, '', '/index.html');
        } else if (params.get('orderId')) {
            const orderId = Number(params.get('orderId'));
            if (Number.isInteger(orderId) && orderId > 0) {
                if (params.get('review') === '1') openReview(orderId);
                else openDetail(orderId);
            }
        }
    }

    function cacheElements() {
        [
            'refreshBtn', 'newOrderBtn', 'keywordInput', 'statusTabs', 'pageSizeSelect',
            'resetFiltersBtn', 'orderTableBody', 'orderCards', 'resultSummary',
            'pageInfo', 'pageNumber', 'prevPageBtn', 'nextPageBtn', 'modal',
            'modalContent', 'toastWrap', 'todayLabel'
        ].forEach(id => {
            el[id] = document.getElementById(id);
        });
    }

    function bindEvents() {
        el.refreshBtn.addEventListener('click', loadOrders);
        el.newOrderBtn.addEventListener('click', openCreateForm);
        el.resetFiltersBtn.addEventListener('click', resetFilters);
        el.prevPageBtn.addEventListener('click', () => changePage(state.page - 1));
        el.nextPageBtn.addEventListener('click', () => changePage(state.page + 1));
        el.pageSizeSelect.addEventListener('change', () => {
            state.size = Number(el.pageSizeSelect.value);
            state.page = 1;
            loadOrders();
        });

        const overdueOnly = document.getElementById('overdueOnly');
        overdueOnly.addEventListener('change', () => {
            state.overdue = overdueOnly.checked;
            state.page = 1;
            loadOrders();
        });

        const dueFrom = document.getElementById('dueFrom');
        const dueTo = document.getElementById('dueTo');
        [dueFrom, dueTo].forEach(input => {
            input.addEventListener('change', () => {
                state.page = 1;
                loadOrders();
            });
        });

        el.keywordInput.addEventListener('input', () => {
            clearTimeout(searchTimer);
            searchTimer = setTimeout(() => {
                state.keyword = el.keywordInput.value.trim();
                state.page = 1;
                loadOrders();
            }, 350);
        });
        el.keywordInput.addEventListener('keydown', event => {
            if (event.key === 'Enter') {
                clearTimeout(searchTimer);
                state.keyword = el.keywordInput.value.trim();
                state.page = 1;
                loadOrders();
            }
        });

        el.statusTabs.addEventListener('click', event => {
            const button = event.target.closest('[data-status]');
            if (!button) return;
            state.status = button.dataset.status;
            state.page = 1;
            el.statusTabs.querySelectorAll('.filter-tab').forEach(tab => {
                tab.classList.toggle('active', tab === button);
            });
            loadOrders();
        });

        document.addEventListener('click', event => {
            const soon = event.target.closest('.soon');
            if (soon) {
                toast(`${soon.dataset.module || '该功能'}将在后续阶段接通`, 'warn');
                return;
            }
            const action = event.target.closest('[data-action]');
            if (!action) return;
            const id = Number(action.dataset.id);
            if (action.dataset.action === 'detail') openDetail(id);
            if (action.dataset.action === 'review') openReview(id);
            if (action.dataset.action === 'edit') {
                const row = state.items.find(item => item.id === id);
                if (row) openEditForm(row);
            }
            if (action.dataset.action === 'close-modal') closeModal();
        });

        el.modal.addEventListener('click', event => {
            if (event.target === el.modal) closeModal();
        });
    }

    async function loadOrders() {
        const requestSeq = ++state.requestSeq;
        const params = new URLSearchParams({
            page: String(state.page),
            size: String(state.size)
        });
        if (state.keyword) params.set('keyword', state.keyword);
        if (state.status) params.set('status', state.status);
        if (state.overdue) params.set('overdue', 'true');

        const dueFrom = document.getElementById('dueFrom');
        const dueTo = document.getElementById('dueTo');
        if (dueFrom && dueFrom.value) params.set('dueFrom', `${dueFrom.value}T00:00:00`);
        if (dueTo && dueTo.value) {
            params.set('dueTo', `${addDays(dueTo.value, 1)}T00:00:00`);
        }

        el.refreshBtn.disabled = true;
        try {
            const data = await api(`/api/orders?${params.toString()}`);
            if (requestSeq !== state.requestSeq) return;
            if (data.items.length === 0 && data.total > 0 && state.page > data.pages) {
                state.page = Math.max(1, data.pages);
                return loadOrders();
            }
            state.items = data.items;
            state.total = data.total;
            state.pages = Math.max(1, data.pages);
            state.page = data.page;
            renderOrders();
        } catch (error) {
            if (requestSeq === state.requestSeq) {
                el.orderTableBody.innerHTML = `<tr><td colspan="7" class="empty">${esc(error.message)}</td></tr>`;
                el.orderCards.innerHTML = `<div class="empty">${esc(error.message)}</div>`;
                el.resultSummary.textContent = '订单读取失败';
                toast(error.message, 'warn');
            }
        } finally {
            el.refreshBtn.disabled = false;
        }
    }

    function renderOrders() {
        const start = state.total === 0 ? 0 : (state.page - 1) * state.size + 1;
        const end = state.total === 0 ? 0 : Math.min(state.total, start + state.items.length - 1);
        const visibleRange = state.total === 0
            ? '当前无匹配订单'
            : `当前显示 ${start}–${end}`;
        el.resultSummary.textContent = `共 ${formatNumber(state.total)} 单，${visibleRange}；列表与总数使用相同筛选条件`;
        el.pageInfo.textContent = state.total === 0
            ? '共 0 单'
            : `显示 ${start}–${end} / 共 ${formatNumber(state.total)} 单`;
        el.pageNumber.textContent = `${state.page} / ${state.pages}`;
        el.prevPageBtn.disabled = state.page <= 1;
        el.nextPageBtn.disabled = state.page >= state.pages;

        if (state.items.length === 0) {
            el.orderTableBody.innerHTML = '<tr><td colspan="7" class="empty">没有符合条件的订单，可调整搜索或筛选条件。</td></tr>';
            el.orderCards.innerHTML = '<div class="empty">没有符合条件的订单。</div>';
            return;
        }

        el.orderTableBody.innerHTML = state.items.map(order => {
            const progress = progressInfo(order);
            const status = statusMeta(order.status);
            const due = dueInfo(order);
            const mutable = isMutable(order.status);
            return `
                <tr>
                    <td>
                        <button class="order-number" data-action="detail" data-id="${order.id}">${esc(order.productionNo)}</button>
                        <div class="customer-number">${esc(order.customerOrderNo)}</div>
                    </td>
                    <td>
                        <div class="product-name">${esc(order.productName)}</div>
                        <div class="line-name" title="${esc(order.lineName)}">${esc(order.routeCode)} · ${esc(order.lineName)}</div>
                    </td>
                    <td>
                        <div class="qty-stack">
                            <div class="qty-line"><b>${formatNumber(order.qty)} 件</b><small>末道 ${formatNumber(order.completedQty)}</small></div>
                            <div class="mini-bar"><i class="${progress.percent >= 100 ? 'green' : ''}" style="width:${progress.percent}%"></i></div>
                        </div>
                    </td>
                    <td>
                        <div class="due-date">${esc(formatDateTime(order.dueAt))}</div>
                        <div class="due-state ${due.overdue ? 'overdue' : ''}">${esc(due.label)}</div>
                    </td>
                    <td><span class="pill ${status.className}">${status.label}</span></td>
                    <td>
                        <div class="ready-flags">
                            <span class="ready-flag ${order.materialReady ? '' : 'not-ready'}">${order.materialReady ? '✓ 物料就绪' : '! 物料未齐'}</span>
                            <span class="ready-flag ${order.programReady ? '' : 'not-ready'}">${order.programReady ? '✓ 程序就绪' : '! 程序未齐'}</span>
                        </div>
                    </td>
                    <td>
                        <div class="row-actions">
                            <button class="btn small" data-action="detail" data-id="${order.id}">详情</button>
                            <button class="btn small" data-action="review" data-id="${order.id}">逾期核查</button>
                            ${mutable ? `<button class="btn small" data-action="edit" data-id="${order.id}" data-permission="order:edit">改交期/数量</button>` : ''}
                        </div>
                    </td>
                </tr>`;
        }).join('');

        el.orderCards.innerHTML = state.items.map(order => {
            const progress = progressInfo(order);
            const status = statusMeta(order.status);
            const due = dueInfo(order);
            const mutable = isMutable(order.status);
            return `
                <article class="order-card">
                    <div class="order-card-top">
                        <button class="order-number" data-action="detail" data-id="${order.id}">${esc(order.productionNo)}</button>
                        <span class="pill ${status.className}">${status.label}</span>
                    </div>
                    <div class="order-card-name">${esc(order.productName)} <span>${esc(order.qty)} 件</span></div>
                    <div class="order-card-meta">
                        <span>${esc(order.customerOrderNo)}</span>
                        <b>${esc(order.routeCode)}</b>
                    </div>
                    <div class="order-card-progress">
                        <span>末道工序已完成 <b>${order.completedQty} / ${order.qty}</b></span>
                        <span>${progress.percent}%</span>
                    </div>
                    <div class="mini-bar"><i class="${progress.percent >= 100 ? 'green' : ''}" style="width:${progress.percent}%"></i></div>
                    <div class="order-card-foot">
                        <span class="${due.overdue ? 'text-red' : ''}">交期 ${esc(formatDateTime(order.dueAt))} · ${esc(due.label)}</span>
                        <span class="order-card-actions">
                            <button class="btn small" data-action="detail" data-id="${order.id}">详情</button>
                            <button class="btn small" data-action="review" data-id="${order.id}">核查</button>
                            ${mutable ? `<button class="btn small" data-action="edit" data-id="${order.id}" data-permission="order:edit">修改</button>` : ''}
                        </span>
                    </div>
                </article>`;
        }).join('');
    }

    async function openDetail(id) {
        try {
            const [order, resources] = await Promise.all([
                api(`/api/orders/${id}`),
                Aps.hasPermission('schedule:edit') ? api('/api/master/resources') : Promise.resolve(null)
            ]);
            const equipment = resources?.equipment || [];
            const status = statusMeta(order.status);
            const progress = progressInfo(order);
            const mutable = isMutable(order.status);
            const operations = order.operations.map(op => {
                const started = op.locked || op.completedQty > 0 || op.scrapQty > 0;
                const designationEditor = Aps.hasPermission('schedule:edit') && !started ? `
                    <div class="route-designated-edit">
                        <label class="field-hint" for="designated-${op.seqNo}">临时指定机台（排产硬约束，仅影响本单）</label>
                        <select class="select" id="designated-${op.seqNo}" data-designated-select data-seq="${op.seqNo}">
                            <option value="">不指定</option>
                            ${equipment.map(eq => `<option value="${esc(eq.code)}"${eq.code === op.designatedEquipmentCode ? ' selected' : ''}>${esc(eq.code)} · ${esc(eq.name || '')}</option>`).join('')}
                        </select>
                        <button class="btn small" type="button" data-designated-save data-seq="${op.seqNo}">保存</button>
                    </div>` : `
                    <div class="route-meta">指定机台：${op.designatedEquipmentCode ? `<b>${esc(op.designatedEquipmentCode)}</b>` : '不指定'}${started ? '（已开工，不可修改）' : ''}</div>`;
                return `
                <div class="route-step">
                    <div class="route-index">${op.seqNo}</div>
                    <div>
                        <div class="route-name">${esc(op.operationName)}
                            <span class="op-status ${esc(op.status)}">${esc(OP_STATUS[op.status] || op.status)}</span>
                        </div>
                        <div class="route-meta">${esc(GROUP_LABELS[op.operationGroup] || op.operationGroup)} · 准备 ${formatMinutes(op.setupMinutes)} 分钟 · 单件 ${formatMinutes(op.unitMinutes)} 分钟</div>
                        <div class="route-meta">报工进度 ${formatNumber(op.completedQty)} / ${formatNumber(op.plannedQty)} 件${op.scrapQty ? ` · 不合格 ${op.scrapQty} 件` : ''}</div>
                        <div class="route-meta">实际开工 ${formatDateTime(op.actualStartAt)} · 实际完工 ${formatDateTime(op.actualEndAt)} · 设备 ${esc(op.actualEquipmentCode || '—')} · 人员 ${esc(op.actualPersonCode || '—')}</div>
                        ${designationEditor}
                    </div>
                    <div class="route-time">${op.completedQty >= op.plannedQty ? '已完成' : `${Math.round(op.completedQty / op.plannedQty * 100)}%`}</div>
                </div>`;
            }).join('');

            openModal(`
                <div class="modal-head">
                    <div class="modal-title-wrap">
                        <div class="modal-title" id="modalTitle">${esc(order.productionNo)} <span class="pill ${status.className}">${status.label}</span></div>
                        <div class="modal-subtitle">${esc(order.customerOrderNo)} · 订单版本 ${order.version}</div>
                    </div>
                    <button class="btn ghost modal-close" data-action="close-modal" aria-label="关闭">
                        <svg class="icon"><use href="#i-close"/></svg>
                    </button>
                </div>
                <div class="modal-body">
                    <div class="detail-grid">
                        ${detailItem('产品名称', order.productName)}
                        ${detailItem('订单数量', `${order.qty} 件`)}
                        ${detailItem('工件尺寸', SIZE_LABELS[order.sizeCode] || order.sizeCode)}
                        ${detailItem('交期', formatDateTime(order.dueAt))}
                        ${detailItem('下单时计划截止', formatDateTime(order.plannedDueAt))}
                        ${detailItem('下单时间', formatDateTime(order.orderDate))}
                        ${detailItem('就绪时间', formatDateTime(order.readyAt))}
                        ${detailItem('产线', order.lineName)}
                        ${detailItem('工艺路线', order.routeCode)}
                        ${detailItem('物料 / 程序', `${order.materialReady ? '物料齐' : '物料未齐'} / ${order.programReady ? '程序齐' : '程序未齐'}`)}
                    </div>
                    <div class="order-progress-head" style="margin-top:16px"><span>末道工序累计合格数量</span><b>${order.completedQty} / ${order.qty} 件 · ${progress.percent}%</b></div>
                    <div class="mini-bar"><i class="${progress.percent >= 100 ? 'green' : ''}" style="width:${progress.percent}%"></i></div>
                    <div class="detail-route-block">
                        <div class="detail-section-title">订单工序快照</div>
                        <div class="route-list">${operations || '<div class="empty">没有工序</div>'}</div>
                    </div>
                </div>
                <div class="modal-foot">
                    <button class="btn" data-action="close-modal">关闭</button>
                    <button class="btn" id="reviewFromDetailBtn">逾期核查 / 处理记录</button>
                    ${mutable ? '<button class="btn primary" id="editFromDetailBtn" data-permission="order:edit">修改交期 / 数量 / 产线</button>' : ''}
                </div>`);
            document.getElementById('reviewFromDetailBtn')
                .addEventListener('click', () => openReview(order.id));
            document.getElementById('editFromDetailBtn')
                ?.addEventListener('click', () => openEditForm(order));
            el.modalContent.querySelectorAll('[data-designated-save]').forEach(button => {
                button.addEventListener('click', async () => {
                    const seqNo = Number(button.dataset.seq);
                    const select = el.modalContent.querySelector(`[data-designated-select][data-seq="${seqNo}"]`);
                    const equipmentCode = select.value;
                    button.disabled = true;
                    const original = button.textContent;
                    button.textContent = '保存中…';
                    try {
                        await api(`/api/orders/${id}/operations/${seqNo}/designated-equipment`, {
                            method: 'PUT',
                            body: JSON.stringify({equipmentCode})
                        });
                        toast(equipmentCode
                            ? `已临时指定机台 ${equipmentCode}；重新试排后按硬约束锁定`
                            : '已取消该工序的指定机台', 'success');
                        await openDetail(id);
                    } catch (error) {
                        toast(error.message, 'warn');
                        button.disabled = false;
                        button.textContent = original;
                    }
                });
            });
        } catch (error) {
            toast(error.message, 'warn');
        }
    }

    async function openReview(id) {
        let review;
        let user;
        try {
            [review, user] = await Promise.all([
                api(`/api/orders/${id}/overdue-review`),
                Aps.whenUserReady()
            ]);
        } catch (error) {
            toast(error.message, 'warn');
            return;
        }
        const canEdit = Boolean(user && Aps.hasPermission('order:edit'));
        const active = isMutable(review.status);
        const status = statusMeta(review.status);
        const plan = review.publishedPlan;
        const planHtml = plan ? `
            <div class="review-plan-facts">
                <strong>最新全局已发布版本 #${plan.runId}</strong>
                <span>发布时间：${esc(formatDateTime(plan.publishedAt))}</span>
                <div class="review-metrics">
                    <span>本订单任务 <b>${formatNumber(plan.taskCount)}</b></span>
                    <span>未分配 <b>${formatNumber(plan.unassignedCount)}</b></span>
                    <span>锁定 <b>${formatNumber(plan.lockedCount)}</b></span>
                    <span>冻结 <b>${formatNumber(plan.frozenCount)}</b></span>
                    <span>本排产最晚结束 <b>${esc(formatDateTime(plan.lastEndAt))}</b></span>
                </div>
                <p>统计口径是“全局最新 PUBLISHED 版本 + 其中本订单的任务”。taskCount 为 0 表示该版本没有本订单任务，不等于本订单从未发布过计划；这里也不包含尚未发布的试排草稿。</p>
            </div>` : `
            <div class="review-plan-facts">
                <strong>当前没有已发布排产版本</strong>
                <p>需要结合实际进度重新试排；试排后仍须按现有流程审批、签收和发布。</p>
            </div>`;
        const operations = (review.operations || []).map(op => `
            <div class="route-step review-operation">
                <div class="route-index">${op.seqNo}</div>
                <div>
                    <div class="route-name">${esc(op.operationName)}
                        <span class="op-status ${esc(op.status)}">${esc(OP_STATUS[op.status] || op.status)}</span>
                        ${op.locked ? '<span class="pill gray">已锁定</span>' : ''}
                    </div>
                    <div class="route-meta">合格报工 ${formatNumber(op.completedQty)} / ${formatNumber(op.plannedQty)} 件${op.scrapQty ? ` · 不合格 ${formatNumber(op.scrapQty)}` : ''}</div>
                    <div class="route-meta">实际开工 ${esc(formatDateTime(op.actualStartAt))} · 实际完工 ${esc(formatDateTime(op.actualEndAt))}</div>
                    <div class="route-meta">实际设备 ${esc(op.actualEquipmentCode || '—')} · 实际人员 ${esc(op.actualPersonCode || '—')} · 指定设备 ${esc(op.designatedEquipmentCode || '不指定')}</div>
                </div>
            </div>`).join('');
        const history = (review.history || []).map(item => `
            <details class="review-history-item">
                <summary>
                    <strong>${esc(item.decisionLabel || REVIEW_DECISIONS[item.decision] || item.decision)}</strong>
                    <span>${esc(item.reviewerName || '未知核查人')} · ${esc(formatDateTime(item.createdAt))}</span>
                </summary>
                <p class="review-history-note">${esc(item.note)}</p>
                <details class="review-snapshot">
                    <summary>查看本次事实快照</summary>
                    <pre>${esc(JSON.stringify(item.facts, null, 2))}</pre>
                </details>
            </details>`).join('');

        const decisionOptions = Object.entries(REVIEW_DECISIONS)
            .map(([value, label]) => `<option value="${value}">${esc(label)}</option>`).join('');
        const guide = Object.entries(REVIEW_GUIDE)
            .map(([value, text]) => `<div><b>${esc(REVIEW_DECISIONS[value])}</b><span>${esc(text)}</span></div>`).join('');

        openModal(`
            <div class="modal-head">
                <div class="modal-title-wrap">
                    <div class="modal-title" id="modalTitle">${esc(review.productionNo)} · 订单核查 <span class="pill ${status.className}">${status.label}</span></div>
                    <div class="modal-subtitle">${esc(review.customerOrderNo)} · ${esc(review.productName)} · 版本 ${review.version}</div>
                </div>
                <button class="btn ghost modal-close" data-action="close-modal" aria-label="关闭"><svg class="icon"><use href="#i-close"/></svg></button>
            </div>
            <div class="modal-body review-body">
                ${review.overdue ? '<div class="review-alert overdue">客户交期已过。核查不等于删除计划，也不会自动改期、取消或重排。</div>' : ''}
                <div class="review-suggestion">
                    <div class="detail-section-title">系统核查建议</div>
                    <strong>${esc(review.suggestion)}</strong>
                    <div class="form-hint">建议只用于辅助判断，最终结论由核查人根据客户沟通、实物进度和现场情况确认。</div>
                </div>
                <div class="detail-grid">
                    ${detailItem('客户交期 due_at', formatDateTime(review.customerDueAt))}
                    ${detailItem('内部完工截止', formatDateTime(review.internalDueAt))}
                    ${detailItem('发货/签收缓冲', `${review.shippingBufferMinutes} 分钟`)}
                    ${detailItem('下单时计划截止', formatDateTime(review.plannedDueAt))}
                    ${detailItem('订单 / 末道完成', `${review.qty} / ${review.completedQty} 件`)}
                    ${detailItem('产线', `${review.lineName || '—'} · ${review.lineCode || '—'}`)}
                    ${detailItem('物料 / 程序', `${review.materialReady ? '物料齐' : '物料未齐'} / ${review.programReady ? '程序齐' : '程序未齐'}`)}
                    ${detailItem('待批改期申请', `${review.pendingDueChangeRequests} 条`)}
                </div>
                <div class="review-section">
                    <div class="detail-section-title">已发布计划与锁定 / 冻结</div>
                    ${planHtml}
                </div>
                <div class="review-section">
                    <div class="detail-section-title">实际进度与工序</div>
                    <div class="route-list">${operations || '<div class="empty">没有工序</div>'}</div>
                </div>
                ${active && canEdit ? `
                    <div class="review-actions">
                        <button class="btn" type="button" id="reviewEditBtn">直接改期 / 改量 / 改线</button>
                        ${review.pendingDueChangeRequests > 0
                            ? '<a class="btn" href="/workflow.html?type=DUE_CHANGE">查看改期申请</a>'
                            : `<a class="btn" href="/workflow.html?type=DUE_CHANGE&amp;orderId=${review.orderId}">发起延期审批</a>`}
                        <button class="btn danger" type="button" id="cancelOrderFromReview">客户确认后取消订单</button>
                    </div>
                    <div class="form-hint">直接改期会同时按发货缓冲重算内部截止并记录原因；若企业要求改期必须审批，请使用延期审批。两种方式都不会自动重排或覆盖已发布计划。</div>
                    <form id="reviewForm" class="review-form">
                        <div class="form-error-banner" id="formError" hidden></div>
                        <div class="detail-section-title">保存核查结论</div>
                        <div class="form-grid">
                            <div class="form-field">
                                <label class="form-label" for="decision">核查结论 *</label>
                                <select class="select" id="decision" name="decision" required>
                                    <option value="">请选择本次处理结论</option>
                                    ${decisionOptions}
                                </select>
                            </div>
                            <div class="form-field full">
                                <label class="form-label" for="reviewNote">核查说明 / 客户沟通结果 / 后续责任人 *</label>
                                <textarea class="input" id="reviewNote" name="note" rows="3" maxlength="1000" required placeholder="例如：已与客户确认新交期；待生产科核对剩余数量和末道报工；由谁在何时反馈"></textarea>
                            </div>
                        </div>
                        <div class="review-guide"><details><summary>每种结论的含义</summary>${guide}</details></div>
                        <div class="modal-foot review-submit-foot">
                            <button class="btn primary" type="submit" id="submitReviewBtn">保存核查记录</button>
                        </div>
                    </form>` : `
                    <div class="snapshot-notice">${active ? '当前账号没有 order:edit 权限，只能查看核查事实和历史，不能保存结论、改期或取消。' : '该订单已关闭，只能查看核查事实和历史；不能再保存新的核查结论、改期、改量、改线或取消。'}</div>
                `}
                <div class="review-section">
                    <div class="detail-section-title">核查历史（最近 20 条）</div>
                    <div class="review-history">${history || '<div class="empty">尚无核查记录</div>'}</div>
                </div>
            </div>
            <div class="modal-foot">
                <button class="btn" data-action="close-modal">关闭</button>
            </div>`);

        document.getElementById('reviewEditBtn')?.addEventListener('click', () => {
            openEditForm({
                ...review,
                id: review.orderId,
                dueAt: review.customerDueAt
            }, true);
        });
        document.getElementById('cancelOrderFromReview')?.addEventListener('click', () => openCancelForm(review));
        const form = document.getElementById('reviewForm');
        form?.addEventListener('submit', async event => {
            event.preventDefault();
            clearFormErrors(form);
            const submit = document.getElementById('submitReviewBtn');
            const payload = {
                decision: form.elements.decision.value,
                note: form.elements.note.value.trim()
            };
            submit.disabled = true;
            submit.textContent = '保存中…';
            try {
                await api(`/api/orders/${id}/overdue-reviews`, {
                    method: 'POST', body: JSON.stringify(payload)
                });
                toast('核查结论和事实快照已保存', 'success');
                await openReview(id);
            } catch (error) {
                showFormError(form, error);
                submit.disabled = false;
                submit.textContent = '保存核查记录';
            }
        });
    }

    function openCancelForm(review) {
        const orderId = review.orderId;
        openModal(`
            <div class="modal-head">
                <div>
                    <div class="modal-title" id="modalTitle">确认取消订单 ${esc(review.productionNo)}</div>
                    <div class="modal-subtitle">这是独立的人工取消操作，不会根据逾期自动执行</div>
                </div>
                <button class="btn ghost modal-close" data-action="close-modal" aria-label="关闭"><svg class="icon"><use href="#i-close"/></svg></button>
            </div>
            <form id="cancelOrderForm">
                <div class="modal-body">
                    <div class="form-error-banner" id="formError" hidden></div>
                    <div class="review-alert danger">
                        取消只把订单状态改为 CANCELLED 并增加版本号；<b>不会删除已发布版本、排产任务、工序或报工</b>，也不会自动取消待批延期、交付、外协等关联事项。已完成、已取消或末道已报满的订单不能取消；取消后也不能直接改交期、数量、产线或自行恢复。
                    </div>
                    <div class="form-grid">
                        <div class="form-field full">
                            <label class="form-label" for="cancelReason">客户确认取消的原因 *</label>
                            <textarea class="input" id="cancelReason" name="reason" rows="4" maxlength="500" required placeholder="请填写客户何时、由谁确认取消，以及取消原因"></textarea>
                        </div>
                        <label class="checkbox-label full"><input type="checkbox" name="confirmed" required> 我已取得客户取消确认，并了解计划、报工及关联事项不会被自动删除或终止。</label>
                    </div>
                </div>
                <div class="modal-foot">
                    <button type="button" class="btn" id="cancelBackBtn">返回核查</button>
                    <button type="submit" class="btn danger" id="submitCancelBtn">确认取消订单</button>
                </div>
            </form>`);
        const form = document.getElementById('cancelOrderForm');
        document.getElementById('cancelBackBtn').addEventListener('click', () => openReview(orderId));
        form.addEventListener('submit', async event => {
            event.preventDefault();
            clearFormErrors(form);
            if (!form.elements.confirmed.checked) return;
            const submit = document.getElementById('submitCancelBtn');
            submit.disabled = true;
            submit.textContent = '正在取消…';
            try {
                await api(`/api/orders/${orderId}/cancel`, {
                    method: 'POST',
                    body: JSON.stringify({
                        reason: form.elements.reason.value.trim(),
                        version: review.version
                    })
                });
                closeModal();
                toast('订单已取消；历史计划、任务和报工均保留', 'success');
                await loadOrders();
                await openReview(orderId);
            } catch (error) {
                showFormError(form, error);
                submit.disabled = false;
                submit.textContent = '确认取消订单';
            }
        });
    }

    async function openCreateForm() {
        if (!await ensureOrderEditor()) return;
        try {
            if (!state.masterLoaded) await loadMasterData();
            const defaultLine = state.lines.some(line => line.code === 'flex') ? 'flex' : state.lines[0]?.code;
            const tomorrow = new Date();
            tomorrow.setDate(tomorrow.getDate() + 1);
            tomorrow.setHours(18, 0, 0, 0);

            openModal(`
                <div class="modal-head">
                    <div>
                        <div class="modal-title" id="modalTitle">新增订单</div>
                        <div class="modal-subtitle">保存时从所选工艺模板生成订单工序快照</div>
                    </div>
                    <button class="btn ghost modal-close" data-action="close-modal" aria-label="关闭"><svg class="icon"><use href="#i-close"/></svg></button>
                </div>
                <form id="createOrderForm">
                    <div class="modal-body">
                        <div class="form-error-banner" id="formError" hidden></div>
                        <div class="form-grid">
                            <div class="form-section-title">客户与产品</div>
                            ${field('customerOrderNo', '客户订单号 *', 'text', '例如：CUST-2026-001', {required: true, maxlength: 64})}
                            ${field('productionNo', '生产编号', 'text', '留空由服务端发号；手工编号需唯一', {maxlength: 64})}
                            ${field('productName', '产品名称 *', 'text', '例如：支座 A', {required: true, maxlength: 128})}
                            ${field('qty', '订单数量 *', 'number', '请输入大于 0 的整数', {required: true, min: 1, step: 1, value: 20})}
                            <div class="form-field">
                                <label class="form-label" for="sizeCode">工件尺寸 *</label>
                                <select class="select" id="sizeCode" name="sizeCode">
                                    <option value="small">小型（small）</option>
                                    <option value="medium">中型（medium）</option>
                                    <option value="long">长件（long）</option>
                                </select>
                            </div>

                            <div class="form-section-title">产线与工艺</div>
                            <div class="form-field">
                                <label class="form-label" for="lineCode">产线 *</label>
                                <select class="select" id="lineCode" name="lineCode">
                                    ${state.lines.map(line => `<option value="${esc(line.code)}" ${line.code === defaultLine ? 'selected' : ''}>${esc(line.shortName)}</option>`).join('')}
                                </select>
                            </div>
                            <div class="form-field">
                                <label class="form-label" for="routeCode">产品 / 工艺路线 *</label>
                                <select class="select" id="routeCode" name="routeCode" required></select>
                            </div>
                            <div class="form-field full">
                                <div class="form-label">工序与标准工时预览</div>
                                <div class="route-preview" id="routePreview"></div>
                                <div class="form-hint">预览按订单数量计算每道工序的准备时间 + 数量 × 单件时间，不含排队、等待和异常。</div>
                            </div>

                            <div class="form-section-title">交期与就绪状态</div>
                            ${field('dueAt', '交期 *', 'datetime-local', '', {required: true, value: toDateTimeInput(tomorrow)})}
                            ${field('readyAt', '预计就绪时间', 'datetime-local', '留空表示现在已就绪')}
                            <div class="form-field full">
                                <div class="checkbox-grid">
                                    <label class="checkbox-label"><input type="checkbox" name="materialReady" checked> 物料已齐套</label>
                                    <label class="checkbox-label"><input type="checkbox" name="programReady" checked> 程序已就绪</label>
                                </div>
                            </div>
                        </div>
                    </div>
                    <div class="modal-foot">
                        <button type="button" class="btn" data-action="close-modal">取消</button>
                        <button type="submit" class="btn primary" id="submitOrderBtn">创建订单</button>
                    </div>
                </form>`);

            const form = document.getElementById('createOrderForm');
            const lineSelect = form.elements.lineCode;
            const routeSelect = form.elements.routeCode;
            lineSelect.addEventListener('change', () => {
                fillRouteSelect(lineSelect.value);
                syncRouteProduct(form);
                updateRoutePreview(form);
            });
            routeSelect.addEventListener('change', () => {
                syncRouteProduct(form);
                updateRoutePreview(form);
            });
            form.elements.qty.addEventListener('input', () => updateRoutePreview(form));
            form.addEventListener('submit', submitCreateOrder);

            fillRouteSelect(lineSelect.value);
            syncRouteProduct(form);
            updateRoutePreview(form);
        } catch (error) {
            toast(error.message, 'warn');
        }
    }

    async function openEditForm(order, returnToReview = false) {
        if (!await ensureOrderEditor()) return;
        if (!isMutable(order.status)) {
            toast('已完成或已取消订单不能再修改交期、数量或产线', 'warn');
            return;
        }
        try {
            if (!state.masterLoaded) await loadMasterData();
        } catch (error) {
            toast(error.message, 'warn');
            return;
        }
        const lineOptions = [...state.lines];
        if (order.lineCode && !lineOptions.some(line => line.code === order.lineCode)) {
            lineOptions.unshift({
                code: order.lineCode,
                name: `${order.lineName || order.lineCode}（当前已停用）`,
                shortName: `${order.lineName || order.lineCode}（当前已停用）`
            });
        }
        openModal(`
            <div class="modal-head">
                <div>
                    <div class="modal-title" id="modalTitle">修改订单</div>
                    <div class="modal-subtitle">${esc(order.productionNo)} · ${esc(order.productName)}</div>
                </div>
                <button class="btn ghost modal-close" data-action="close-modal" aria-label="关闭"><svg class="icon"><use href="#i-close"/></svg></button>
            </div>
            <form id="editOrderForm">
                <div class="modal-body">
                    <div class="form-error-banner" id="formError" hidden></div>
                    <div class="form-grid">
                        ${field('qty', '订单数量 *', 'number', '不能小于任一道工序已报工数量', {required: true, min: 1, step: 1, value: order.qty})}
                        ${field('dueAt', '客户交期 *', 'datetime-local', '', {required: true, value: toDateTimeInput(order.dueAt)})}
                        <div class="form-field">
                            <label class="form-label" for="lineCode">订单产线 *</label>
                            <select class="select" id="lineCode" name="lineCode" required>
                                ${order.lineCode ? '' : '<option value="">请选择产线</option>'}
                                ${lineOptions.map(line => `<option value="${esc(line.code)}" ${line.code === order.lineCode ? 'selected' : ''}>${esc(line.name || line.shortName)} · ${esc(line.code)}</option>`).join('')}
                            </select>
                        </div>
                        <div class="form-field full">
                            <div class="form-hint">调整产线只更新订单当前归属，用于后续排产和数据范围；不会自动更换工艺路线、重写订单工序快照，也不会覆盖已发布版本。若已指定机台不属于新产线，请随后在工序中同步调整，否则可能无法排产。</div>
                        </div>
                        <div class="form-field full">
                            <div class="form-hint">当前末道工序已完成 ${order.completedQty} 件。修改数量不会删除历史报工；保存后形成新的订单数据，已发布排产版本不会被覆盖。</div>
                        </div>
                        <div class="form-field full">
                            <label class="form-label" for="changeReason">本次修改原因 *</label>
                            <textarea class="input" id="changeReason" name="reason" rows="3" maxlength="500" required placeholder="例如：客户书面确认延期、数量调整或产线平衡；原因会写入审计日志"></textarea>
                        </div>
                    </div>
                </div>
                <div class="modal-foot">
                    <button type="button" class="btn" data-action="close-modal">取消</button>
                    <button type="submit" class="btn primary" id="submitOrderBtn">保存修改</button>
                </div>
            </form>`);

        const form = document.getElementById('editOrderForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            const payload = {
                qty: Number(form.elements.qty.value),
                dueAt: form.elements.dueAt.value,
                version: order.version,
                lineCode: form.elements.lineCode.value,
                reason: form.elements.reason.value.trim()
            };
            const submit = document.getElementById('submitOrderBtn');
            submit.disabled = true;
            submit.textContent = '保存中…';
            clearFormErrors(form);
            try {
                const updated = await api(`/api/orders/${order.id}/delivery`, {
                    method: 'PUT', body: JSON.stringify(payload)
                });
                closeModal();
                toast('订单交期、数量和产线已保存；请另行重新试排并发布', 'success');
                await loadOrders();
                if (returnToReview) await openReview(updated.id);
                else await openDetail(updated.id);
            } catch (error) {
                showFormError(form, error);
                submit.disabled = false;
                submit.textContent = '保存修改';
            }
        });
    }

    async function submitCreateOrder(event) {
        event.preventDefault();
        const form = event.currentTarget;
        const submit = document.getElementById('submitOrderBtn');
        clearFormErrors(form);

        const payload = {
            customerOrderNo: form.elements.customerOrderNo.value.trim(),
            productionNo: form.elements.productionNo.value.trim() || null,
            productName: form.elements.productName.value.trim(),
            qty: Number(form.elements.qty.value),
            dueAt: form.elements.dueAt.value,
            readyAt: form.elements.readyAt.value || null,
            sizeCode: form.elements.sizeCode.value,
            routeCode: form.elements.routeCode.value,
            materialReady: form.elements.materialReady.checked,
            programReady: form.elements.programReady.checked
        };

        submit.disabled = true;
        submit.textContent = '创建中…';
        try {
            const created = await api('/api/orders', {
                method: 'POST', body: JSON.stringify(payload)
            });
            closeModal();
            toast('订单已创建，工序快照已生成', 'success');
            resetFilters(false);
            state.page = 1;
            await loadOrders();
            await openDetail(created.id);
            try {
                const preview = await api('/api/schedule/preview', {
                    method: 'POST',
                    body: JSON.stringify({triggerType: 'ORDER_CHANGE', note: `新订单 ${created.productionNo} 创建后自动试排`})
                });
                toast(`已生成试排草稿 #${preview.run.id}，可在排产甘特图查看`, 'success');
            } catch (previewError) {
                toast(`订单已保存，但自动试排失败：${previewError.message}`, 'warn');
            }
        } catch (error) {
            showFormError(form, error);
            submit.disabled = false;
            submit.textContent = '创建订单';
        }
    }

    async function loadMasterData() {
        const data = await api('/api/master/order-form');
        state.lines = data.lines;
        state.routes = data.routes;
        state.masterLoaded = true;
    }

    function fillRouteSelect(lineCode) {
        const select = document.getElementById('routeCode');
        const routes = state.routes.filter(route => route.lineCode === lineCode);
        select.innerHTML = routes.map(route =>
            `<option value="${esc(route.code)}">${esc(route.productName)} · ${esc(route.code)}</option>`
        ).join('');
        select.disabled = routes.length === 0;
    }

    function syncRouteProduct(form) {
        const route = currentRoute(form);
        if (route && form.elements.productName) {
            form.elements.productName.value = route.productName;
        }
    }

    function updateRoutePreview(form) {
        const preview = document.getElementById('routePreview');
        const route = currentRoute(form);
        if (!route) {
            preview.innerHTML = '<div class="empty">该产线暂无可选工艺路线</div>';
            return;
        }
        const qty = Math.max(0, Number(form.elements.qty.value) || 0);
        const rows = route.operations.map(op => {
            const minutes = Math.ceil(op.setupMinutes + qty * op.unitMinutes);
            return `<div class="preview-op">
                <span>${esc(op.seq)}. ${esc(op.name)}</span>
                <span class="preview-group">${esc(GROUP_LABELS[op.group] || op.group)}</span>
                <span class="minutes">${formatNumber(minutes)} 分钟</span>
            </div>`;
        }).join('');
        const total = route.operations.reduce((sum, op) =>
            sum + Math.ceil(op.setupMinutes + qty * op.unitMinutes), 0);
        preview.innerHTML = rows + `<div class="preview-total">合计 ${formatNumber(total)} 分钟（约 ${(total / 60).toFixed(1)} 小时）</div>`;
    }

    function currentRoute(form) {
        const code = form.elements.routeCode.value;
        return state.routes.find(route => route.code === code);
    }

    function changePage(page) {
        if (page < 1 || page > state.pages || page === state.page) return;
        state.page = page;
        loadOrders();
        document.querySelector('.orders-card')?.scrollIntoView({behavior: 'smooth', block: 'start'});
    }

    function resetFilters(reload = true) {
        state.keyword = '';
        state.status = '';
        state.overdue = false;
        state.page = 1;
        el.keywordInput.value = '';
        const overdueOnly = document.getElementById('overdueOnly');
        if (overdueOnly) overdueOnly.checked = false;
        el.statusTabs.querySelectorAll('.filter-tab').forEach(tab => {
            tab.classList.toggle('active', tab.dataset.status === '');
        });
        const dueFrom = document.getElementById('dueFrom');
        const dueTo = document.getElementById('dueTo');
        if (dueFrom) dueFrom.value = '';
        if (dueTo) dueTo.value = '';
        if (reload) loadOrders();
    }

    async function api(url, options = {}) {
        return Aps.api(url, options);
    }

    async function ensureOrderEditor() {
        const user = await Aps.whenUserReady();
        if (user && Aps.hasPermission('order:edit')) return true;
        toast('当前账号没有新增或修改订单的权限', 'warn');
        return false;
    }

    function showFormError(form, error) {
        const banner = document.getElementById('formError');
        banner.hidden = false;
        banner.textContent = error.message;
        Object.entries(error.fieldErrors || {}).forEach(([name, message]) => {
            const input = form.elements[name];
            if (!input) return;
            input.setAttribute('aria-invalid', 'true');
            const field = input.closest('.form-field');
            if (!field) return;
            let errorNode = field.querySelector('.field-error');
            if (!errorNode) {
                errorNode = document.createElement('div');
                errorNode.className = 'field-error';
                field.appendChild(errorNode);
            }
            errorNode.textContent = message;
        });
    }

    function clearFormErrors(form) {
        form.querySelectorAll('[aria-invalid="true"]').forEach(input => input.removeAttribute('aria-invalid'));
        form.querySelectorAll('.field-error').forEach(node => node.remove());
        const banner = document.getElementById('formError');
        if (banner) {
            banner.hidden = true;
            banner.textContent = '';
        }
    }

    function openModal(content) {
        el.modalContent.innerHTML = content;
        if (!el.modal.open) el.modal.showModal();
    }

    function closeModal() {
        if (el.modal.open) el.modal.close();
    }

    function toast(message, type = '') {
        const node = document.createElement('div');
        node.className = `toast ${type}`;
        node.textContent = message;
        el.toastWrap.appendChild(node);
        setTimeout(() => node.remove(), 3800);
    }

    function field(name, label, type, placeholder, options = {}) {
        const attrs = [
            `id="${name}"`, `name="${name}"`, `type="${type}"`,
            `class="input"`, placeholder ? `placeholder="${esc(placeholder)}"` : '',
            options.required ? 'required' : '',
            options.maxlength ? `maxlength="${options.maxlength}"` : '',
            options.min !== undefined ? `min="${options.min}"` : '',
            options.step !== undefined ? `step="${options.step}"` : '',
            options.value !== undefined ? `value="${esc(options.value)}"` : ''
        ].filter(Boolean).join(' ');
        return `<div class="form-field">
            <label class="form-label" for="${name}">${label}</label>
            <input ${attrs}>
        </div>`;
    }

    function detailItem(label, value) {
        return `<div class="detail-item"><div class="detail-label">${esc(label)}</div><div class="detail-value">${esc(value ?? '—')}</div></div>`;
    }

    function progressInfo(order) {
        const percent = order.qty > 0 ? Math.min(100, Math.round(order.completedQty / order.qty * 100)) : 0;
        return {percent};
    }

    function statusMeta(status) {
        return STATUS[status] || {label: status || '未知', className: 'gray'};
    }

    function isMutable(status) {
        return status !== 'COMPLETED' && status !== 'CANCELLED';
    }

    function dueInfo(order) {
        if (order.status === 'COMPLETED') return {label: '订单已完成', overdue: false};
        if (order.status === 'CANCELLED') return {label: '订单已取消', overdue: false};
        const due = new Date(order.dueAt);
        const now = new Date();
        if (due < now) return {label: '客户交期已过，请核查', overdue: true};
        const days = (due - now) / 86400000;
        if (days <= 3) return {label: '3 天内到期', overdue: false};
        return {label: '尚未到交期', overdue: false};
    }

    function formatDateTime(value) {
        if (!value) return '—';
        return String(value).replace('T', ' ').slice(0, 16);
    }

    function formatMinutes(value) {
        return Number.isInteger(value) ? String(value) : Number(value).toFixed(1);
    }

    function formatNumber(value) {
        return new Intl.NumberFormat('zh-CN').format(Number(value) || 0);
    }

    function toDateTimeInput(value) {
        if (typeof value === 'string') return value.slice(0, 16);
        const pad = number => String(number).padStart(2, '0');
        return `${value.getFullYear()}-${pad(value.getMonth() + 1)}-${pad(value.getDate())}T${pad(value.getHours())}:${pad(value.getMinutes())}`;
    }

    function addDays(dateString, days) {
        const date = new Date(`${dateString}T00:00:00`);
        date.setDate(date.getDate() + days);
        const pad = number => String(number).padStart(2, '0');
        return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
    }

    function esc(value) {
        return String(value ?? '').replace(/[&<>"']/g, char => ({
            '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
        }[char]));
    }
})();
