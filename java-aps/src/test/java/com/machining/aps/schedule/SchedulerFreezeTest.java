package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Operation;
import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.Person;
import com.machining.aps.schedule.ScheduleModels.PreviousTask;
import com.machining.aps.schedule.ScheduleModels.ResourceInterval;
import com.machining.aps.schedule.ScheduleModels.ScheduleInput;
import com.machining.aps.schedule.ScheduleModels.ScheduleResult;
import com.machining.aps.schedule.ScheduleModels.ScheduledTask;
import com.machining.aps.schedule.ScheduleModels.SchedulingOptions;
import com.machining.aps.schedule.ScheduleModels.WorkWindow;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SchedulerFreezeTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 14, 8, 0);
    private static final LocalDateTime DUE = NOW.plusHours(10);

    @Test
    void higherPriorityNewOrderCannotTakeFutureFrozenSlot() {
        Order frozenOrder = order(1, "V-FREEZE-OLD", 101, DUE, List.of(operation(0, 10, false)));
        Order urgentNew = order(2, "V-FREEZE-NEW", 102, NOW.plusHours(2),
                List.of(operation(0, 10, false)));
        PreviousTask previous = previous(frozenOrder, 0, 0, 10,
                "M1", "P1", NOW, NOW.plusHours(1));

        ScheduleResult result = schedule(List.of(frozenOrder, urgentNew), 1, 1, true,
                List.of(previous), List.of());

        ScheduledTask frozen = task(result, 1, 0);
        ScheduledTask newer = task(result, 2, 0);
        assertThat(frozen.startAt()).isEqualTo(NOW);
        assertThat(frozen.frozen()).isTrue();
        assertThat(frozen.locked()).isTrue();
        assertThat(newer.startAt()).isEqualTo(NOW.plusHours(1));
        assertThat(newer.frozen()).isFalse();
    }

    @Test
    void downtimeAtFrozenStartIsAnExplicitConflictInsteadOfMovingTask() {
        Order order = order(1, "V-FREEZE-DOWN", 101, DUE, List.of(operation(0, 10, false)));
        PreviousTask previous = previous(order, 0, 0, 10,
                "M1", "P1", NOW, NOW.plusHours(1));
        ResourceInterval downtime = new ResourceInterval("M1", NOW, NOW.plusHours(2), "故障");

        assertThatThrownBy(() -> schedule(List.of(order), 1, 1, true,
                List.of(previous), List.of(downtime)))
                .isInstanceOf(FrozenPlanConflictException.class)
                .hasMessageContaining("冻结计划无法保持")
                .hasMessageContaining("停机");
    }

    @Test
    void predecessorRunningPastFrozenStartIsAConflict() {
        Operation first = operation(0, 20, false);
        Operation second = operation(1, 10, false);
        Order order = order(1, "V-FREEZE-PREV", 101, DUE, List.of(first, second));
        PreviousTask previous = previous(order, 1, 0, 10,
                "M1", "P1", NOW.plusMinutes(30), NOW.plusHours(1).plusMinutes(30));

        assertThatThrownBy(() -> schedule(List.of(order), 1, 1, true,
                List.of(previous), List.of()))
                .isInstanceOf(FrozenPlanConflictException.class)
                .hasMessageContaining("前序或准备工作");
    }

    @Test
    void changedFrozenQuantityIsRejectedUntilPlannerUnlocksOrAdjustsIt() {
        Order order = order(1, "V-FREEZE-QTY", 101, DUE, List.of(operation(0, 12, false)));
        PreviousTask previous = previous(order, 0, 0, 10,
                "M1", "P1", NOW, NOW.plusHours(1));

        assertThatThrownBy(() -> schedule(List.of(order), 1, 1, true,
                List.of(previous), List.of()))
                .isInstanceOf(FrozenPlanConflictException.class)
                .hasMessageContaining("工序数量");
    }

    @Test
    void previousSplitSegmentsAreAllPreservedWithoutEnablingFreshSplitting() {
        Order order = order(1, "V-FREEZE-SPLIT", 101, DUE, List.of(operation(0, 10, false)));
        PreviousTask first = previous(order, 0, 0, 5,
                "M1", "P1", NOW, NOW.plusMinutes(30));
        PreviousTask second = previous(order, 0, 1, 5,
                "M2", "P2", NOW, NOW.plusMinutes(30));

        ScheduleResult result = schedule(List.of(order), 2, 1, true,
                List.of(first, second), List.of());

        assertThat(result.tasks()).hasSize(2);
        assertThat(result.tasks()).allSatisfy(task -> {
            assertThat(task.startAt()).isEqualTo(NOW);
            assertThat(task.frozen()).isTrue();
            assertThat(task.allocatedQty()).isEqualTo(5);
        });
        assertThat(result.tasks()).extracting(ScheduledTask::splitNo).containsExactly(0, 1);
        assertThat(result.tasks()).extracting(ScheduledTask::machineCode)
                .containsExactly("M1", "M2");
    }

    @Test
    void legacySplitWithoutAllocatedQuantitiesFailsClosedInsteadOfDuplicatingFullQuantity() {
        Order order = order(1, "V-FREEZE-LEGACY-SPLIT", 101, DUE,
                List.of(operation(0, 10, false)));
        PreviousTask first = previous(order, 0, 0, 0,
                "M1", "P1", NOW, NOW.plusHours(1));
        PreviousTask second = previous(order, 0, 1, 0,
                "M2", "P2", NOW, NOW.plusHours(1));

        assertThatThrownBy(() -> schedule(List.of(order), 2, 1, true,
                List.of(first, second), List.of()))
                .isInstanceOf(FrozenPlanConflictException.class)
                .hasMessageContaining("缺少各段分配数量");
    }

    @Test
    void minChangeKeepsPreviousResourcesWhenEnabledAndOriginalChoiceWhenDisabled() {
        Order order = order(1, "V-MIN-CHANGE", 101, DUE, List.of(operation(0, 10, false)));
        PreviousTask previous = previous(order, 0, 0, 10,
                "M2", "P2", NOW, NOW.plusHours(1));

        ScheduleResult preserved = schedule(List.of(order), 2, 0, true,
                List.of(previous), List.of());
        ScheduleResult reprepare = schedule(List.of(order), 2, 0, false,
                List.of(previous), List.of());

        assertThat(preserved.tasks().getFirst().machineCode()).isEqualTo("M2");
        assertThat(preserved.tasks().getFirst().personCode()).isEqualTo("P2");
        assertThat(preserved.tasks().getFirst().startAt()).isEqualTo(NOW);
        assertThat(preserved.tasks().getFirst().frozen()).isFalse();
        assertThat(reprepare.tasks().getFirst().machineCode()).isEqualTo("M1");
    }

    private static ScheduledTask task(ScheduleResult result, long orderId, int opIndex) {
        return result.tasks().stream()
                .filter(task -> task.orderId() == orderId && task.opIndex() == opIndex)
                .findFirst().orElseThrow();
    }

    private static Operation operation(int seq, int qty, boolean locked) {
        return new Operation((seq + 1) * 10, "工序" + seq, "MILL", 0, 6, qty, 0,
                false, locked, locked ? "M1" : null, locked ? "P1" : null,
                null, 0, null, null, null, "INTERNAL", false, false, 0, null);
    }

    private static Order order(long id, String key, long lotId, LocalDateTime due,
                               List<Operation> operations) {
        return new Order(id, key, "虚拟件", "R-FREEZE", "L1", due,
                NOW.minusDays(1), NOW, "medium", true, true, operations,
                lotId, "L01", due, null, "NORMAL", 0);
    }

    private static PreviousTask previous(Order order, int opIndex, int splitNo, int qty,
                                         String machine, String person,
                                         LocalDateTime start, LocalDateTime end) {
        return new PreviousTask(order.id(), order.lotId(), opIndex, splitNo, qty,
                machine, person, start, end);
    }

    private static ScheduleResult schedule(List<Order> orders, int machineCount,
                                           int freezeDays, boolean minChange,
                                           List<PreviousTask> previous,
                                           List<ResourceInterval> downtime) {
        List<Machine> machines = new ArrayList<>();
        List<Person> people = new ArrayList<>();
        for (int i = 1; i <= machineCount; i++) {
            String code = "M" + i;
            machines.add(new Machine(code, code, "MILL", "虚拟规格", "medium",
                    List.of("L1"), 0, 1, Map.of(), Map.of()));
            people.add(new Person("P" + i, "P" + i, Set.of(code)));
        }
        ScheduleInput input = new ScheduleInput(NOW, 30, 2, machines, people, orders,
                downtime, List.of(), List.of(new WorkWindow(NOW, NOW.plusHours(12))),
                Map.of("MILL", List.of("MILL")),
                new SchedulingOptions("DUE_DATE", false, freezeDays, minChange, 3),
                List.of(), List.of(), false, Map.of(), previous);
        return Scheduler.schedule(input);
    }
}
