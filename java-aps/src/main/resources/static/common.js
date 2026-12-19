(() => {
    'use strict';

    const MANAGEMENT_ROLES = ['ADMIN', 'PLANNER'];
    const ALL_ROLES = ['ADMIN', 'PLANNER', 'OPERATOR'];
    const NAV_ITEMS = [
        {page: 'dashboard', href: '/dashboard.html', icon: 'dashboard', label: '交付总览', roles: MANAGEMENT_ROLES, permission: 'dashboard:view', group: '经营分析'},
        {page: 'kpi', href: '/kpi.html', icon: 'compare', label: '经营 KPI', roles: MANAGEMENT_ROLES, permission: 'kpi:view', group: '经营分析'},
        {page: 'board', href: '/board.html', icon: 'capacity', label: '车间电子看板', roles: MANAGEMENT_ROLES, permission: 'board:view', group: '经营分析'},
        {page: 'alerts', href: '/alerts.html', icon: 'warning', label: '预警中心', roles: MANAGEMENT_ROLES, permission: 'alert:view', group: '经营分析'},
        {page: 'orders', href: '/index.html', icon: 'orders', label: '订单与交期', roles: MANAGEMENT_ROLES, permission: 'order:view', group: '计划与准备'},
        {page: 'gantt', href: '/gantt.html', icon: 'gantt', label: '排产甘特图', roles: MANAGEMENT_ROLES, permission: 'schedule:view', group: '计划与准备'},
        {page: 'approvals', href: '/approvals.html', icon: 'check', label: '计划审批与签收', roles: MANAGEMENT_ROLES, anyPermissions: ['plan:submit', 'plan:approve', 'plan:sign', 'schedule:publish'], group: '计划与准备'},
        {page: 'workflow', href: '/workflow.html', icon: 'edit', label: '异常与变更审批', roles: MANAGEMENT_ROLES, anyPermissions: ['order:view', 'order:edit', 'exception:view', 'exception:edit', 'process:edit', 'urgent:decide', 'overtime:approve', 'worktime:approve', 'due:change'], group: '计划与准备'},
        {page: 'exceptions', href: '/exceptions.html', icon: 'scenario', label: '异常模拟与重排', roles: MANAGEMENT_ROLES, permission: 'exception:view', group: '计划与准备'},
        {page: 'readiness', href: '/readiness.html', icon: 'clock', label: '齐套与准备', roles: MANAGEMENT_ROLES, permission: 'readiness:view', group: '计划与准备'},
        {page: 'reports', href: '/reports.html', icon: 'report', label: '工序报工', roles: ALL_ROLES, permission: 'report:view', group: '生产执行'},
        {page: 'batches', href: '/batches.html', icon: 'orders', label: '生产批次', roles: MANAGEMENT_ROLES, permission: 'batch:view', group: '生产执行'},
        {page: 'deliveries', href: '/deliveries.html', icon: 'download', label: '分批交付', roles: MANAGEMENT_ROLES, permission: 'delivery:view', group: '生产执行'},
        {page: 'quality', href: '/quality.html', icon: 'check', label: '质量检验', roles: MANAGEMENT_ROLES, permission: 'quality:view', group: '生产执行'},
        {page: 'outsourcing', href: '/outsourcing.html', icon: 'scenario', label: '外协与返工', roles: MANAGEMENT_ROLES, permission: 'outsourcing:view', group: '生产执行'},
        {page: 'trace', href: '/trace.html', icon: 'search', label: '生产编号追溯', roles: ALL_ROLES, permission: 'trace:view', group: '生产执行'},
        {page: 'routes', href: '/routes.html', icon: 'edit', label: '产线与工序预设', roles: MANAGEMENT_ROLES, permission: 'master:view', group: '主数据'},
        {page: 'resources', href: '/resources.html', icon: 'capacity', label: '产能与人员', roles: MANAGEMENT_ROLES, permission: 'master:view', group: '主数据'},
        {page: 'maintenance', href: '/maintenance.html', icon: 'clock', label: '设备保养', roles: MANAGEMENT_ROLES, permission: 'maintenance:view', group: '主数据'},
        {page: 'imports', href: '/imports.html', icon: 'download', label: 'Excel 导入', roles: MANAGEMENT_ROLES, permission: 'import:manage', allDataScope: true, group: '系统管理'},
        {page: 'settings', href: '/settings.html', icon: 'edit', label: '系统设置', roles: ['ADMIN'], permission: 'settings:manage', group: '系统管理'},
        {page: 'users', href: '/users.html', icon: 'user', label: '账号与岗位权限', roles: ['ADMIN'], permission: 'user:manage', group: '系统管理'}
    ];
    // 当前版本聚焦 PC 端；保留旧移动导航容器，但不继续扩展手机页面。
    const MOBILE_PAGES = [];
    const ICON_PATHS = {
        dashboard: '<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/>',
        gantt: '<path d="M4 5h16M4 12h10M4 19h7"/><path d="M8 8h8M11 15h9"/>',
        orders: '<path d="M6 3h12v18l-3-2-3 2-3-2-3 2z"/><path d="M9 8h6M9 12h6"/>',
        capacity: '<path d="M4 20V10M10 20V4M16 20v-7M22 20H2"/>',
        scenario: '<path d="M21 12a9 9 0 1 1-2.64-6.36"/><path d="M21 3v6h-6"/>',
        report: '<path d="M12 3v12"/><path d="m7 10 5 5 5-5"/><path d="M5 21h14"/>',
        edit: '<path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4z"/>',
        plus: '<path d="M12 5v14M5 12h14"/>',
        search: '<circle cx="11" cy="11" r="7"/><path d="m20 20-4-4"/>',
        close: '<path d="m6 6 12 12M18 6 6 18"/>',
        refresh: '<path d="M20 11a8 8 0 1 0-2.34 5.66"/><path d="M20 4v7h-7"/>',
        clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
        check: '<path d="m5 12 4 4L19 6"/>',
        warning: '<path d="M12 3 2 21h20z"/><path d="M12 9v5M12 18h.01"/>',
        play: '<path d="m8 5 11 7-11 7z"/>',
        compare: '<path d="M8 3 4 7l4 4M4 7h16M16 21l4-4-4-4M20 17H4"/>',
        download: '<path d="M12 3v12"/><path d="m7 10 5 5 5-5M5 21h14"/>',
        user: '<circle cx="12" cy="8" r="4"/><path d="M4 21a8 8 0 0 1 16 0"/>',
        logout: '<path d="M10 4H5v16h5M14 8l4 4-4 4M18 12H9"/>',
        key: '<circle cx="8" cy="15" r="4"/><path d="m11 12 9-9M17 6l3 3M14 9l3 3"/>',
        arrow: '<path d="M5 12h14M13 6l6 6-6 6"/>',
        downtime: '<path d="M14.7 6.3a4 4 0 0 0-5.4 5.4L4 17v3h3l5.3-5.3a4 4 0 0 0 5.4-5.4l-2.6 2.6-2.4-2.4z"/>'
    };

    let csrfToken;
    let currentUser = null;
    let permissionObserver = null;
    let resolveUserReady;
    const userReady = new Promise(resolve => { resolveUserReady = resolve; });

    function esc(value) {
        return String(value ?? '').replace(/[&<>"']/g, char => ({
            '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
        }[char]));
    }

    function icon(name, className = '') {
        return `<svg class="icon ${className}" aria-hidden="true"><use href="#i-${esc(name)}"/></svg>`;
    }

    function initIcons() {
        document.querySelectorAll('svg[width="0"][height="0"]').forEach(node => node.remove());
        const sprite = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
        sprite.setAttribute('width', '0');
        sprite.setAttribute('height', '0');
        sprite.style.position = 'absolute';
        sprite.setAttribute('aria-hidden', 'true');
        sprite.innerHTML = Object.entries(ICON_PATHS).map(([name, paths]) =>
            `<symbol id="i-${name}" viewBox="0 0 24 24">${paths}</symbol>`).join('');
        document.body.prepend(sprite);
    }

    function initShell() {
        initIcons();
        renderNavigation(null);
        loadCurrentUser();
    }

    function renderNavigation(user) {
        const page = document.body.dataset.page;
        const visible = item => canAccessItem(user, item);
        const desktop = document.getElementById('desktopNav');
        if (desktop) {
            const allowed = NAV_ITEMS.filter(visible);
            const groups = [...new Set(allowed.map(item => item.group || '功能'))];
            desktop.innerHTML = groups.map(group => {
                const links = allowed.filter(item => (item.group || '功能') === group).map(item => {
                    const active = item.page === page;
                    return `<a class="nav-item${active ? ' active' : ''}" href="${item.href}"${active ? ' aria-current="page"' : ''}>
                        ${icon(item.icon)}<span>${item.label}</span>
                    </a>`;
                }).join('');
                return `<section class="nav-group"><div class="nav-group-label">${esc(group)}</div>${links}</section>`;
            }).join('');
        }
        const mobile = document.getElementById('mobileNavIn');
        if (mobile) {
            mobile.innerHTML = MOBILE_PAGES.map(name => NAV_ITEMS.find(nav => nav.page === name))
                .filter(visible).map(item => {
                    const active = item.page === page;
                    return `<a class="mobile-tab${active ? ' active' : ''}" href="${item.href}"${active ? ' aria-current="page"' : ''}>
                        ${icon(item.icon)}<span>${item.label.replace('与交期', '').replace('排产甘特图', '甘特').replace('报工与追溯', '报工')}</span>
                    </a>`;
                }).join('');
        }
    }

    function applyRouteGuard(user) {
        const page = document.body.dataset.page;
        const current = NAV_ITEMS.find(item => item.page === page);
        if (current && !canAccessItem(user, current)) {
            const fallback = firstAccessibleHref(user);
            if (fallback && fallback !== window.location.pathname) {
                window.location.replace(fallback);
            }
        }
    }

    function homeForRole(roleOrUser) {
        const user = typeof roleOrUser === 'object' ? roleOrUser : null;
        const role = user ? user.role : roleOrUser;
        if (user) return firstAccessibleHref(user) || '/reports.html';
        return role === 'OPERATOR' ? '/reports.html' : '/dashboard.html';
    }

    function canAccessHref(href, roleOrUser) {
        if (!href || !roleOrUser) return false;
        let pathname;
        try {
            pathname = new URL(href, window.location.origin).pathname;
        } catch (error) {
            return false;
        }
        const item = NAV_ITEMS.find(nav => nav.href === pathname
            || (pathname === '/' && nav.page === 'dashboard'));
        if (!item) return false;
        if (typeof roleOrUser === 'object') return canAccessItem(roleOrUser, item);
        return item.roles.includes(roleOrUser);
    }

    function canAccessItem(user, item) {
        if (!user) return false;
        if (item.allDataScope && user.dataScope !== 'ALL') return false;
        if (Array.isArray(user.permissions)) {
            if (item.anyPermissions) {
                return item.anyPermissions.some(code => user.permissions.includes(code));
            }
            if (item.permission) return user.permissions.includes(item.permission);
        }
        return item.roles.includes(user.role);
    }

    function firstAccessibleHref(user) {
        const preferred = user.role === 'OPERATOR'
            ? ['reports', 'board', 'trace'] : ['dashboard', 'orders', 'reports'];
        const ordered = [...preferred, ...NAV_ITEMS.map(item => item.page)];
        for (const page of ordered) {
            const item = NAV_ITEMS.find(nav => nav.page === page);
            if (item && canAccessItem(user, item)) return item.href;
        }
        return null;
    }

    function hasPermission(code) {
        return Boolean(currentUser && Array.isArray(currentUser.permissions)
            && currentUser.permissions.includes(code));
    }

    async function loadCurrentUser() {
        const box = document.getElementById('userBox');
        try {
            const user = await api('/api/auth/me');
            if (!user || !user.username) {
                if (box) box.innerHTML = '';
                return;
            }
            currentUser = user;
            if (box) {
                box.innerHTML = `<div class="user-line">${icon('user')}<span>${esc(user.displayName || user.username)}</span>
                    <span class="pill gray">${esc(roleLabel(user.role))}</span></div>
                    <div class="user-actions">
                        <button class="btn small ghost" id="passwordBtn" type="button">${icon('key')}修改密码</button>
                        <button class="btn small ghost logout-btn" id="logoutBtn" type="button">${icon('logout')}退出</button>
                    </div>`;
                document.getElementById('logoutBtn').addEventListener('click', logout);
                document.getElementById('passwordBtn').addEventListener('click', openPasswordDialog);
            }
            ensureAccountButton(user);
            document.body.dataset.role = user.role;
            renderNavigation(user);
            applyPermissions(document, user.role, user);
            applyRouteGuard(user);
            if (!permissionObserver) {
                permissionObserver = new MutationObserver(records => {
                    records.forEach(record => record.addedNodes.forEach(node => {
                        if (node.nodeType === Node.ELEMENT_NODE) applyPermissions(node, user.role);
                    }));
                });
                permissionObserver.observe(document.body, {childList: true, subtree: true});
            }
            document.dispatchEvent(new CustomEvent('aps:user', {detail: user}));
        } catch (error) {
            if (box) box.innerHTML = '';
        } finally {
            resolveUserReady(currentUser);
        }
    }

    function ensureAccountButton(user) {
        const actions = document.querySelector('.top-actions');
        if (!actions || document.getElementById('accountMenuBtn')) return;
        const button = document.createElement('button');
        button.className = 'btn small ghost account-menu-btn';
        button.id = 'accountMenuBtn';
        button.type = 'button';
        button.title = '账号与密码';
        button.innerHTML = `${icon('user')}<span>${esc(user.displayName || user.username)}</span>`;
        button.addEventListener('click', openAccountDialog);
        actions.appendChild(button);
    }

    function openAccountDialog() {
        if (!currentUser) return;
        const person = currentUser.personCode
            ? `人员编号 ${esc(currentUser.personCode)}`
            : '未绑定生产人员档案';
        const content = openModal('当前账号', `
            <div class="account-summary">
                <div class="account-avatar">${icon('user')}</div>
                <div><strong>${esc(currentUser.displayName || currentUser.username)}</strong>
                    <div class="muted">@${esc(currentUser.username)} · ${esc(roleLabel(currentUser.role))}</div>
                    <div class="muted">${person}</div>
                </div>
            </div>`, `
            <button class="btn" type="button" data-account-password>${icon('key')}修改密码</button>
            <button class="btn danger-ghost" type="button" data-account-logout>${icon('logout')}退出登录</button>
            <button class="btn primary" type="button" data-modal-close>关闭</button>`);
        content.querySelector('[data-account-password]').addEventListener('click', () => {
            closeModal();
            openPasswordDialog();
        });
        content.querySelector('[data-account-logout]').addEventListener('click', logout);
    }

    function openPasswordDialog() {
        const content = openModal('修改登录密码', `
            <form id="passwordForm" autocomplete="off">
                <div class="form-grid">
                    <label class="form-field full"><span>当前密码</span>
                        <input class="input" type="password" name="currentPassword" required autocomplete="current-password">
                    </label>
                    <label class="form-field full"><span>新密码（至少 8 位）</span>
                        <input class="input" type="password" name="newPassword" minlength="8" maxlength="72" required autocomplete="new-password">
                    </label>
                    <label class="form-field full"><span>再次输入新密码</span>
                        <input class="input" type="password" name="confirmPassword" minlength="8" maxlength="72" required autocomplete="new-password">
                    </label>
                </div>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="passwordForm">保存新密码</button>`);
        const form = content.querySelector('#passwordForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            clearFormErrors(content);
            const values = new FormData(form);
            const currentPassword = String(values.get('currentPassword') || '');
            const newPassword = String(values.get('newPassword') || '');
            const confirmPassword = String(values.get('confirmPassword') || '');
            if (newPassword !== confirmPassword) {
                showFormError(content, new Error('两次输入的新密码不一致'));
                return;
            }
            const submit = content.querySelector('[type="submit"]');
            setBusy(submit, true, '保存中…');
            try {
                await api('/api/auth/password', {
                    method: 'PUT',
                    body: JSON.stringify({currentPassword, newPassword})
                });
                closeModal();
                toast('密码已修改，下次登录请使用新密码', 'success');
            } catch (error) {
                showFormError(content, error);
            } finally {
                setBusy(submit, false);
            }
        });
    }

    function roleLabel(role) {
        return {ADMIN: '管理员', PLANNER: '计划员', OPERATOR: '操作员'}[role] || role || '';
    }

    function applyPermissions(root = document, knownRole = currentUser?.role,
                              knownUser = currentUser) {
        if (!knownRole) return;
        const selector = '[data-roles],[data-permission],[data-any-permission]';
        const nodes = [];
        if (root.nodeType === Node.ELEMENT_NODE && root.matches(selector)) nodes.push(root);
        if (root.querySelectorAll) nodes.push(...root.querySelectorAll(selector));
        nodes.forEach(node => {
            let allowed = true;
            if (node.dataset.roles) {
                const roles = node.dataset.roles.split(',').map(value => value.trim());
                allowed = roles.includes(knownRole);
            }
            if (allowed && node.dataset.permission && Array.isArray(knownUser?.permissions)) {
                allowed = knownUser.permissions.includes(node.dataset.permission);
            }
            if (allowed && node.dataset.anyPermission && Array.isArray(knownUser?.permissions)) {
                const codes = node.dataset.anyPermission.split(',').map(value => value.trim());
                allowed = codes.some(code => knownUser.permissions.includes(code));
            }
            node.hidden = !allowed;
        });
    }

    async function logout() {
        try {
            await api('/api/auth/logout', {method: 'POST'});
        } finally {
            csrfToken = undefined;
            window.location.assign('/login.html');
        }
    }

    async function getCsrf() {
        if (csrfToken !== undefined) return csrfToken;
        try {
            const response = await fetch('/api/auth/csrf', {credentials: 'same-origin'});
            csrfToken = response.ok ? await response.json() : null;
        } catch (error) {
            csrfToken = null;
        }
        return csrfToken;
    }

    async function api(url, options = {}) {
        const method = String(options.method || 'GET').toUpperCase();
        const headers = {...(options.headers || {})};
        if (options.body && !(options.body instanceof FormData) && !headers['Content-Type']) {
            headers['Content-Type'] = 'application/json';
        }
        if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
            const token = await getCsrf();
            if (token && token.token) headers[token.headerName || 'X-CSRF-TOKEN'] = token.token;
        }
        let response;
        try {
            response = await fetch(url, {...options, method, headers, credentials: 'same-origin'});
        } catch (error) {
            const networkError = new Error('无法连接服务器，请确认后端服务仍在运行');
            networkError.cause = error;
            throw networkError;
        }
        const text = await response.text();
        let data = null;
        if (text) {
            try {
                data = JSON.parse(text);
            } catch (error) {
                data = null;
            }
        }
        if (!response.ok) {
            if (response.status === 401 && !url.startsWith('/api/auth/')
                    && !window.location.pathname.endsWith('/login.html')) {
                const next = encodeURIComponent(window.location.pathname + window.location.search);
                window.location.assign(`/login.html?next=${next}`);
            }
            if (data?.code === 'PASSWORD_CHANGE_REQUIRED'
                    && !window.location.pathname.endsWith('/login.html')) {
                window.location.assign('/login.html');
            }
            const error = new Error(data?.message || `请求失败（HTTP ${response.status}）`);
            error.status = response.status;
            error.code = data?.code;
            error.fieldErrors = data?.fieldErrors || {};
            throw error;
        }
        return data;
    }

    function resetCsrf() {
        csrfToken = undefined;
    }

    function toast(message, type = '') {
        let wrap = document.getElementById('toastWrap');
        if (!wrap) {
            wrap = document.createElement('div');
            wrap.id = 'toastWrap';
            wrap.className = 'toast-wrap';
            wrap.setAttribute('aria-live', 'polite');
            document.body.appendChild(wrap);
        }
        const node = document.createElement('div');
        node.className = `toast ${type}`;
        node.textContent = message;
        wrap.appendChild(node);
        setTimeout(() => node.remove(), 4200);
    }

    function ensureModal() {
        let modal = document.getElementById('modal');
        if (!modal) {
            modal = document.createElement('dialog');
            modal.id = 'modal';
            modal.setAttribute('aria-labelledby', 'modalTitle');
            const content = document.createElement('div');
            content.id = 'modalContent';
            modal.appendChild(content);
            document.body.appendChild(modal);
        }
        return modal;
    }

    function openModal(title, body, footer = '') {
        const modal = ensureModal();
        const content = document.getElementById('modalContent');
        content.innerHTML = `<div class="modal-head">
                <h2 class="modal-title" id="modalTitle">${esc(title)}</h2>
                <button class="btn ghost small icon-btn" type="button" data-modal-close aria-label="关闭">${icon('close')}</button>
            </div>
            <div class="modal-body">${body}</div>
            ${footer ? `<div class="modal-foot">${footer}</div>` : ''}`;
        content.querySelectorAll('[data-modal-close]').forEach(button =>
            button.addEventListener('click', closeModal));
        if (!modal.open) modal.showModal();
        return content;
    }

    function closeModal() {
        const modal = document.getElementById('modal');
        if (modal && modal.open) modal.close();
    }

    function showFormError(container, error) {
        const banner = container.querySelector('[data-form-error]');
        if (banner) {
            banner.hidden = false;
            banner.textContent = error.message || '提交失败，请稍后重试';
        }
        const form = container.querySelector('form');
        if (!form) return;
        form.querySelectorAll('[aria-invalid="true"]').forEach(input => input.removeAttribute('aria-invalid'));
        form.querySelectorAll('.field-error').forEach(node => node.remove());
        Object.entries(error.fieldErrors || {}).forEach(([name, message]) => {
            const input = form.elements[name];
            if (!input) return;
            input.setAttribute('aria-invalid', 'true');
            const field = input.closest('.form-field');
            if (!field) return;
            const node = document.createElement('div');
            node.className = 'field-error';
            node.textContent = message;
            field.appendChild(node);
        });
    }

    function clearFormErrors(container) {
        const banner = container.querySelector('[data-form-error]');
        if (banner) {
            banner.hidden = true;
            banner.textContent = '';
        }
        container.querySelectorAll('[aria-invalid="true"]').forEach(input => input.removeAttribute('aria-invalid'));
        container.querySelectorAll('.field-error').forEach(node => node.remove());
    }

    function setBusy(button, busy, busyText = '处理中…') {
        if (!button) return;
        if (busy) {
            button.dataset.originalHtml = button.innerHTML;
            button.disabled = true;
            button.textContent = busyText;
        } else {
            button.disabled = false;
            if (button.dataset.originalHtml) button.innerHTML = button.dataset.originalHtml;
        }
    }

    function fmtDateTime(value) {
        return value ? String(value).replace('T', ' ').slice(0, 16) : '—';
    }

    function fmtDate(value) {
        return value ? String(value).slice(0, 10) : '—';
    }

    function fmtTime(value) {
        return value ? String(value).replace('T', ' ').slice(11, 16) : '—';
    }

    function fmtNumber(value) {
        return new Intl.NumberFormat('zh-CN').format(Number(value) || 0);
    }

    function fmtPercent(value, digits = 1) {
        return `${(Number(value || 0) * 100).toFixed(digits)}%`;
    }

    function fmtHours(minutes) {
        return `${(Number(minutes || 0) / 60).toFixed(1)} h`;
    }

    function pad(number) {
        return String(number).padStart(2, '0');
    }

    function toDateTimeInput(value) {
        if (typeof value === 'string') return value.slice(0, 16);
        const date = value || new Date();
        return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
    }

    function dateTimeOffset(hours, roundToHalfHour = false) {
        const date = new Date();
        if (roundToHalfHour) {
            date.setSeconds(0, 0);
            const minutes = date.getMinutes();
            date.setMinutes(minutes <= 30 ? 30 : 60);
        }
        date.setHours(date.getHours() + hours);
        return toDateTimeInput(date);
    }

    function downloadCsv(filename, headers, rows) {
        const quote = value => {
            const text = String(value ?? '');
            return /[",\r\n]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
        };
        const csv = [headers, ...rows].map(row => row.map(quote).join(',')).join('\r\n');
        const blob = new Blob([`﻿${csv}`], {type: 'text/csv;charset=utf-8'});
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = filename;
        document.body.appendChild(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    }

    const RUN_STATUS = {
        DRAFT: {label: '试排草稿', className: 'amber'},
        PUBLISHED: {label: '当前发布', className: 'green'},
        ARCHIVED: {label: '已归档', className: 'gray'}
    };
    const TRIGGERS = {
        MANUAL: '手动试排',
        ORDER_CHANGE: '订单变更',
        URGENT_ORDER: '急单/插单',
        EQUIPMENT_FAILURE: '设备故障',
        PERSON_LEAVE: '人员请假'
    };

    function pill(label, className = 'gray') {
        return `<span class="pill ${esc(className)}">${esc(label)}</span>`;
    }

    function runStatusPill(status) {
        const meta = RUN_STATUS[status] || {label: status || '未知', className: 'gray'};
        return pill(meta.label, meta.className);
    }

    function riskPill(risk) {
        const map = {
            late: ['延期风险', 'red'],
            urgent: ['3 天内到期', 'amber'],
            soon: ['7 天内到期', 'blue'],
            normal: ['交期正常', 'green'],
            done: ['已完成', 'gray']
        };
        const meta = map[risk] || [risk || '待核查', 'gray'];
        return pill(meta[0], meta[1]);
    }

    function emptyState(message, action = '') {
        return `<div class="empty-state"><div class="empty-icon">${icon('clock')}</div>
            <div>${esc(message)}</div>${action ? `<div class="empty-action">${action}</div>` : ''}</div>`;
    }

    /**
     * 渲染“上一页 / 下一页”分页条（配合后端 PageResponse：{items,total,page,size,pages}）。
     * onPage(targetPage) 由调用方实现，通常是重新请求并渲染表格。
     */
    function renderPager(container, pageData, onPage) {
        if (!container) return;
        if (!pageData || pageData.pages <= 1) {
            container.innerHTML = '';
            return;
        }
        const {page, pages, total} = pageData;
        container.innerHTML = `
            <button class="btn small" type="button" data-pager="prev" ${page <= 1 ? 'disabled' : ''}>上一页</button>
            <span class="pager-info">第 ${page} / ${pages} 页，共 ${total} 条</span>
            <button class="btn small" type="button" data-pager="next" ${page >= pages ? 'disabled' : ''}>下一页</button>`;
        container.querySelector('[data-pager="prev"]')?.addEventListener('click', () => {
            if (page > 1) onPage(page - 1);
        });
        container.querySelector('[data-pager="next"]')?.addEventListener('click', () => {
            if (page < pages) onPage(page + 1);
        });
    }

    /**
     * 弹窗 JSON 表单的统一提交绑定，替代各页面重复的 submit → clearFormErrors →
     * setBusy → api(JSON) → showFormError/closeModal 样板。
     *
     * options:
     *  - url / method：提交地址与方法（默认 POST；可以传函数 (form) => 动态值）
     *  - payload(form)：自定义请求体（默认按 FormData 收集首值；checkbox 用 :checked 标记）
     *  - savedText：成功提示（默认“已保存”，传空串则不提示）
     *  - closeOnSaved：成功后是否关闭弹窗（默认 true）
     *  - onSaved(result, form)：成功回调（默认关闭弹窗 + toast）
     *  - onError(error, form)：失败回调；返回 true 表示已自行处理，不再显示通用错误
     * 返回解绑函数。
     */
    function bindJsonForm(form, options = {}) {
        if (!form) return () => {};
        const handler = async event => {
            event.preventDefault();
            clearFormErrors(form);
            const container = form.closest('.modal-body') || form;
            const submit = form.querySelector('[type="submit"]')
                || container.parentElement?.querySelector('.modal-foot [type="submit"]');
            setBusy(submit, true, options.busyText || '保存中…');
            try {
                const payload = typeof options.payload === 'function'
                    ? options.payload(form)
                    : collectFormPayload(form);
                const url = typeof options.url === 'function' ? options.url(form) : options.url;
                const method = typeof options.method === 'function'
                    ? options.method(form) : (options.method || 'POST');
                const result = await api(url, {method, body: JSON.stringify(payload)});
                const handled = options.onSaved?.(result, form);
                if (handled === false) return;
                if (options.closeOnSaved !== false) closeModal();
                if (options.savedText !== '') toast(options.savedText || '已保存', 'success');
            } catch (error) {
                const handled = options.onError?.(error, form);
                if (handled !== true) showFormError(container, error);
            } finally {
                setBusy(submit, false);
            }
        };
        form.addEventListener('submit', handler);
        return () => form.removeEventListener('submit', handler);
    }

    /** 默认表单收集：同名字段取首个值；未勾选的 checkbox 不提交；多选按逗号拼接。 */
    function collectFormPayload(form) {
        const data = new FormData(form);
        const payload = {};
        for (const [name, value] of data.entries()) {
            if (name in payload) {
                payload[name] = [].concat(payload[name], value).join(',');
            } else {
                payload[name] = value;
            }
        }
        return payload;
    }

    /**
     * 极简表格渲染：列定义 → 表格 HTML，自动转义文本、统一空态。
     * columns: [{title, field, render?(row), className?, titleClassName?}]
     * render 返回 HTML（需自行用 Aps.esc 转义）；不写 render 时取 row[field] 并转义。
     */
    function tableHtml({columns, rows, emptyText = '暂无数据', tableClass = 'table'} = {}) {
        const head = columns.map(column =>
            `<th${column.titleClassName ? ` class="${column.titleClassName}"` : ''}>${esc(column.title ?? '')}</th>`
        ).join('');
        const body = rows && rows.length
            ? rows.map(row => `<tr${row._rowClass ? ` class="${esc(row._rowClass)}"` : ''}>${
                columns.map(column => {
                    const content = column.render
                        ? column.render(row)
                        : esc(row[column.field] ?? '');
                    return `<td${column.className ? ` class="${column.className}"` : ''}>${content}</td>`;
                }).join('')
            }</tr>`).join('')
            : `<tr><td colspan="${columns.length}">${emptyState(emptyText)}</td></tr>`;
        return `<table class="${esc(tableClass)}"><thead><tr>${head}</tr></thead><tbody>${body}</tbody></table>`;
    }

    function renderTable(container, options) {
        if (!container) return;
        container.innerHTML = tableHtml(options);
    }

    function init() {
        initShell();
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init, {once: true});
    } else {
        init();
    }

    window.Aps = {
        api, resetCsrf, esc, icon, toast, openModal, closeModal, showFormError,
        clearFormErrors, setBusy, fmtDateTime, fmtDate, fmtTime, fmtNumber,
        fmtPercent, fmtHours, toDateTimeInput, dateTimeOffset, downloadCsv,
        pill, runStatusPill, riskPill, emptyState, roleLabel, applyPermissions,
        homeForRole, canAccessHref, hasPermission, canAccessItem,
        getUser: () => currentUser, whenUserReady: () => userReady,
        openAccountDialog, openPasswordDialog, renderPager,
        bindJsonForm, collectFormPayload, tableHtml, renderTable
    };
})();
