package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.OrderResult;
import com.machining.aps.schedule.ScheduleModels.ScheduleResult;
import com.machining.aps.schedule.ScheduleModels.ScheduledTask;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class UrgentImpactScopeTest {
    private static final LocalDateTime DUE = LocalDateTime.of(2035, 1, 10, 18, 0);

    @Test
    void summaryCountsTaskChangesAndImpactsOnlyForVisibleOrders() {
        Order visible = order(100, "FLEX-100", "flex");
        Order foreign = order(200, "LONG-200", "long");
        LocalDateTime start = LocalDateTime.of(2035, 1, 5, 8, 0);

        ScheduleResult before = result(
                orderResult(visible, DUE.minusDays(1), "on_time",
                        task(visible, "M1", "P1", start)),
                orderResult(foreign, DUE.minusDays(1), "on_time",
                        task(foreign, "M9", "P9", start)));
        ScheduleResult after = result(
                orderResult(visible, DUE.plusDays(2), "late",
                        task(visible, "M2", "P2", start.plusHours(2))),
                orderResult(foreign, DUE.plusDays(2), "late",
                        task(foreign, "M8", "P8", start.plusHours(2))));

        UrgentImpactScope.Summary summary = UrgentImpactScope.summarize(
                before, after, Set.of(visible.id()));

        assertThat(summary.beforeOnTime()).isEqualTo(1);
        assertThat(summary.afterOnTime()).isZero();
        assertThat(summary.beforeLate()).isZero();
        assertThat(summary.afterLate()).isEqualTo(1);
        assertThat(summary.comparison().changed()).isEqualTo(1);
        assertThat(summary.comparison().machineChanges()).isEqualTo(1);
        assertThat(summary.comparison().startChanges()).isEqualTo(1);
        assertThat(summary.comparison().personChanges()).isEqualTo(1);
        assertThat(summary.comparison().impacts()).hasSize(1);
        assertThat(summary.comparison().impacts().get(0).orderId()).isEqualTo(visible.id());
        assertThat(summary.comparison().scopeFiltered()).isTrue();
    }

    @Test
    void emptyVisibleSetFailsClosedForAllCountsAndImpacts() {
        Order visible = order(100, "FLEX-100", "flex");
        LocalDateTime start = LocalDateTime.of(2035, 1, 5, 8, 0);
        ScheduleResult before = result(orderResult(visible, DUE.minusDays(1), "on_time",
                task(visible, "M1", "P1", start)));
        ScheduleResult after = result(orderResult(visible, DUE.plusDays(2), "late",
                task(visible, "M2", "P2", start.plusHours(2))));

        UrgentImpactScope.Summary summary = UrgentImpactScope.summarize(
                before, after, Set.of());

        assertThat(summary.beforeOnTime()).isZero();
        assertThat(summary.afterOnTime()).isZero();
        assertThat(summary.beforeLate()).isZero();
        assertThat(summary.afterLate()).isZero();
        assertThat(summary.comparison().changed()).isZero();
        assertThat(summary.comparison().machineChanges()).isZero();
        assertThat(summary.comparison().startChanges()).isZero();
        assertThat(summary.comparison().personChanges()).isZero();
        assertThat(summary.comparison().impacts()).isEmpty();
        assertThat(summary.comparison().scopeFiltered()).isTrue();
    }

    private static Order order(long id, String key, String lineCode) {
        return new Order(id, key, "虚拟产品", "R-TEST", lineCode, DUE,
                DUE.minusDays(20), DUE.minusDays(10), "small", true, true, List.of());
    }

    private static ScheduledTask task(Order order, String machine, String person,
                                     LocalDateTime start) {
        return new ScheduledTask(order.id(), order.orderKey(), 0, "虚拟工序", "MILL",
                machine, person, start, start.plusHours(1), 60, 60, 1,
                0, 1, true, false, false, false);
    }

    private static OrderResult orderResult(Order order, LocalDateTime completion,
                                           String risk, ScheduledTask task) {
        return new OrderResult(order, 1, completion, null, risk, List.of(task));
    }

    private static ScheduleResult result(OrderResult... orders) {
        List<ScheduledTask> tasks = java.util.Arrays.stream(orders)
                .flatMap(order -> order.tasks().stream())
                .toList();
        return new ScheduleResult(tasks, List.of(orders), List.of(), List.of(), null);
    }
}
