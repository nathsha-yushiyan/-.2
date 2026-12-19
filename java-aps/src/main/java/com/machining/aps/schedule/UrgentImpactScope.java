package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.Comparison;
import com.machining.aps.schedule.ScheduleModels.OrderResult;
import com.machining.aps.schedule.ScheduleModels.ScheduleResult;
import com.machining.aps.schedule.ScheduleModels.ScheduledTask;

import java.util.List;
import java.util.Set;

/** Keeps the what-if simulation global while reporting only order-visible effects. */
final class UrgentImpactScope {
    private UrgentImpactScope() {
    }

    static Summary summarize(ScheduleResult before, ScheduleResult after,
                             Set<Long> visibleOrderIds) {
        if (visibleOrderIds == null) {
            return new Summary(before.metrics().onTime(), after.metrics().onTime(),
                    before.metrics().late(), after.metrics().late(),
                    Scheduler.compare(before, after));
        }
        ScheduleResult scopedBefore = onlyVisibleOrders(before, visibleOrderIds);
        ScheduleResult scopedAfter = onlyVisibleOrders(after, visibleOrderIds);
        int[] beforeCounts = counts(scopedBefore.orderResults());
        int[] afterCounts = counts(scopedAfter.orderResults());
        Comparison compared = Scheduler.compare(scopedBefore, scopedAfter);
        Comparison scopedComparison = new Comparison(compared.changed(),
                compared.machineChanges(), compared.startChanges(), compared.personChanges(),
                compared.impacts(), compared.frozenConflicts(), true);
        return new Summary(beforeCounts[0], afterCounts[0], beforeCounts[1], afterCounts[1],
                scopedComparison);
    }

    private static ScheduleResult onlyVisibleOrders(ScheduleResult result, Set<Long> orderIds) {
        List<ScheduledTask> tasks = result.tasks().stream()
                .filter(task -> orderIds.contains(task.orderId()))
                .toList();
        List<OrderResult> orders = result.orderResults().stream()
                .filter(order -> orderIds.contains(order.orderId()))
                .toList();
        return new ScheduleResult(tasks, orders, result.machineLoads(), result.peopleLoads(),
                result.metrics());
    }

    /** Same active/on-time/late semantics as OutcomeCalculator, restricted to visible orders. */
    private static int[] counts(List<OrderResult> orders) {
        int onTime = 0;
        int late = 0;
        for (OrderResult order : orders) {
            if ("late".equals(order.risk())) {
                late++;
            }
            if (order.remainingQty() > 0 && order.completionAt() != null
                    && order.order().effectiveDueAt() != null
                    && !order.completionAt().isAfter(order.order().effectiveDueAt())) {
                onTime++;
            }
        }
        return new int[]{onTime, late};
    }

    record Summary(int beforeOnTime, int afterOnTime, int beforeLate, int afterLate,
                   Comparison comparison) {
    }
}
