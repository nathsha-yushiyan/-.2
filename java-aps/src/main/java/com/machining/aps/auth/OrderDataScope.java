package com.machining.aps.auth;

import com.machining.aps.common.ApiException;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Order-level data scope shared by operational modules. SELF is handled by the
 * report/task queries because those rows have a person/reporter owner; modules
 * without an order owner fail closed instead of treating SELF as全厂.
 */
@Component
public class OrderDataScope {
    private final OrderAccessMapper mapper;
    private final RbacService rbacService;

    public OrderDataScope(OrderAccessMapper mapper, RbacService rbacService) {
        this.mapper = mapper;
        this.rbacService = rbacService;
    }

    public AppUserDetails requireUser() {
        return CurrentUser.details()
                .orElseThrow(() -> ApiException.unauthorized("UNAUTHORIZED", "请先登录"));
    }

    public OrderAccessMapper.OrderScope requireOrder(long orderId) {
        OrderAccessMapper.OrderScope order = mapper.findOrderScope(orderId);
        if (order == null) {
            throw ApiException.notFound("订单不存在");
        }
        return order;
    }

    /** For order-centric batch/delivery operations that have no personal owner column. */
    public OrderAccessMapper.OrderScope requireAccessibleOrder(long orderId) {
        OrderAccessMapper.OrderScope order = requireOrder(orderId);
        requireAccessibleLine(order.lineCode());
        return order;
    }

    public void requireAccessibleLine(String lineCode) {
        AppUserDetails user = requireUser();
        if (!"ALL".equals(user.dataScope()) && !canAccessLine(user, lineCode)) {
            throw denied();
        }
    }

    public boolean canAccessLine(AppUserDetails user, String lineCode) {
        return rbacService.canAccessLine(user, lineCode);
    }

    public Map<Long, String> findOrderLines(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> lines = new HashMap<>();
        for (OrderAccessMapper.OrderScope order : mapper.findOrderScopesByIds(orderIds)) {
            lines.put(order.id(), order.lineCode());
        }
        return lines;
    }

    /** SELF task-pool access is additionally constrained by the bound person's qualifications. */
    public void assertReportLineAccess(long orderId) {
        AppUserDetails user = requireUser();
        if (restrictToLines(user) && !rbacService.canAccessLine(user, requireOrder(orderId).lineCode())) {
            throw denied();
        }
    }

    public LineFilter reportLineFilter(AppUserDetails user) {
        if (!restrictToLines(user)) {
            return new LineFilter(false, Set.of());
        }
        return new LineFilter(true, user.lineCodes());
    }

    /** Orders have no reliable owner column: SELF and unknown scopes fail closed. */
    public LineFilter orderLineFilter(AppUserDetails user) {
        if ("ALL".equals(user.dataScope())) {
            return new LineFilter(false, Set.of());
        }
        if (restrictToLines(user)) {
            return new LineFilter(true, user.lineCodes());
        }
        return new LineFilter(true, Set.of());
    }

    public boolean selfOnlyReports(AppUserDetails user) {
        return "OPERATOR".equals(user.role())
                || "SELF".equals(user.dataScope())
                || "LINE_SELF".equals(user.dataScope())
                || !user.hasPermission("report:view-all");
    }

    public boolean ownPersonRequired(AppUserDetails user) {
        return "OPERATOR".equals(user.role())
                || "SELF".equals(user.dataScope())
                || "LINE_SELF".equals(user.dataScope());
    }

    private static boolean restrictToLines(AppUserDetails user) {
        return "LINE".equals(user.dataScope()) || "LINE_SELF".equals(user.dataScope());
    }

    private static ApiException denied() {
        return ApiException.forbidden("ORDER_DATA_SCOPE_DENIED",
                "当前账号的数据范围不允许访问该订单");
    }

    public record LineFilter(boolean restricted, Set<String> lineCodes) {
        public LineFilter {
            lineCodes = Set.copyOf(lineCodes);
        }
    }
}
