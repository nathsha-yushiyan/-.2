package com.machining.aps.demo;

import com.machining.aps.common.BusinessClock;
import com.machining.aps.master.RouteTemplate;
import com.machining.aps.order.OrderMapper;
import com.machining.aps.order.OrderPersistence.NewOrderOperation;
import com.machining.aps.order.OrderPersistence.NewSalesOrder;
import com.machining.aps.order.OrderPersistence.SalesOrder;
import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Operation;
import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.Person;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Seeds only an empty database with the same fictional data as the verified Demo. */
@Component
@org.springframework.core.annotation.Order(10)
@ConditionalOnProperty(name = "app.seed-demo", havingValue = "true", matchIfMissing = true)
public class DemoDataInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoDataInitializer.class);

    private final DemoSeedMapper seedMapper;
    private final OrderMapper orderMapper;
    private final BusinessClock clock;

    public DemoDataInitializer(DemoSeedMapper seedMapper, OrderMapper orderMapper, BusinessClock clock) {
        this.seedMapper = seedMapper;
        this.orderMapper = orderMapper;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (seedMapper.countOrders() > 0) {
            return;
        }
        if (seedMapper.countLines() > 0 || seedMapper.countRoutes() > 0) {
            log.warn("Demo seed skipped because master data already exists but sales orders are empty");
            return;
        }

        seedMasterData();
        seedOrders();
        log.info("Seeded fictional demo master data and 26 orders");
    }

    private void seedMasterData() {
        DemoMasterData.LINES.forEach(seedMapper::insertLine);

        List<Machine> machines = DemoMasterData.machines();
        for (Machine machine : machines) {
            seedMapper.insertEquipment(machine);
            for (String lineCode : machine.lineCodes()) {
                seedMapper.insertEquipmentLine(machine.code(), lineCode);
            }
        }
        for (Person person : DemoMasterData.people(machines)) {
            seedMapper.insertPerson(person);
            for (String equipmentCode : person.qualifiedEquipmentCodes()) {
                seedMapper.insertQualification(person.code(), equipmentCode);
            }
        }
        DemoMasterData.allowedGroups().forEach((from, targets) -> {
            for (int i = 0; i < targets.size(); i++) {
                seedMapper.insertSubstitution(from, targets.get(i), i);
            }
        });
        for (RouteTemplate route : DemoMasterData.routes()) {
            seedMapper.insertRoute(route);
            for (RouteTemplate.OperationTemplate op : route.operations()) {
                seedMapper.insertRouteOperation(route.code(), op);
            }
        }
        for (int weekday = 1; weekday <= 7; weekday++) {
            seedMapper.insertDailyShift(weekday);
        }
    }

    private void seedOrders() {
        LocalDateTime now = clock.now();
        Map<String, RouteTemplate> routes = DemoOrders.routeMap();
        List<Order> orders = DemoOrders.initialOrders(now, routes);
        for (Order order : orders) {
            List<Operation> operations = order.operations();
            int qty = operations.getFirst().plannedQty();
            boolean allComplete = operations.stream().allMatch(Operation::complete);
            boolean anyProgress = operations.stream().anyMatch(op -> op.completedQty() > 0);
            String status = allComplete ? "COMPLETED" : anyProgress ? "IN_PROGRESS" : "OPEN";

            orderMapper.insert(new NewSalesOrder(
                    "SO-" + order.orderKey(), order.orderKey(), order.productName(), qty,
                    order.dueAt(), null, order.orderDate(), order.readyAt(), order.sizeCode(),
                    order.routeCode(), order.lineCode(), order.materialReady(),
                    order.programReady(), status));
            SalesOrder saved = orderMapper.selectByProductionNo(order.orderKey());
            for (Operation op : operations) {
                String opStatus = op.complete() ? "COMPLETED" : op.completedQty() > 0 ? "IN_PROGRESS" : "PENDING";
                orderMapper.insertOperation(new NewOrderOperation(saved.id(), op.seq() + 1,
                        op.name(), op.group(), op.setupMinutes(), op.unitMinutes(),
                        op.plannedQty(), op.completedQty(), 0, opStatus, op.locked()));
            }
            String lotStatus = "OPEN".equals(status) ? "PENDING" : status;
            seedMapper.insertLot(saved.id(), "L01", qty, lotStatus);
            long lotId = seedMapper.lastInsertId();
            int copied = seedMapper.copyOrderOperationsToLot(lotId, saved.id());
            if (copied != operations.size()) {
                throw new IllegalStateException("Demo lot operation snapshot count mismatch for order "
                        + order.orderKey());
            }
        }
    }
}
