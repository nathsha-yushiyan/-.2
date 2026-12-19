package com.machining.aps.demo;

import com.machining.aps.common.BusinessClock;
import com.machining.aps.order.OrderMapper;
import com.machining.aps.order.OrderPersistence.NewOrderOperation;
import com.machining.aps.order.OrderPersistence.SalesOrder;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DemoDataInitializerTest {

    @Test
    void createsDefaultLotAndCopiesOperationProgressForEverySeededOrder() {
        DemoSeedMapper seedMapper = mock(DemoSeedMapper.class);
        OrderMapper orderMapper = mock(OrderMapper.class);
        BusinessClock clock = mock(BusinessClock.class);
        when(seedMapper.countOrders()).thenReturn(0);
        when(seedMapper.countLines()).thenReturn(0);
        when(seedMapper.countRoutes()).thenReturn(0);
        when(clock.now()).thenReturn(LocalDateTime.of(2026, 12, 18, 8, 0));

        AtomicLong ids = new AtomicLong();
        Map<Long, Integer> operationCounts = new HashMap<>();
        when(orderMapper.selectByProductionNo(anyString())).thenAnswer(invocation -> {
            SalesOrder order = mock(SalesOrder.class);
            when(order.id()).thenReturn(ids.incrementAndGet());
            return order;
        });
        when(orderMapper.insertOperation(any(NewOrderOperation.class))).thenAnswer(invocation -> {
            NewOrderOperation operation = invocation.getArgument(0);
            operationCounts.merge(operation.orderId(), 1, Integer::sum);
            return 1;
        });
        when(seedMapper.copyOrderOperationsToLot(anyLong(), anyLong())).thenAnswer(invocation ->
                operationCounts.getOrDefault(invocation.getArgument(1), 0));

        new DemoDataInitializer(seedMapper, orderMapper, clock).run(null);

        assertEquals(75, operationCounts.values().stream().mapToInt(Integer::intValue).sum());

        verify(seedMapper, times(26)).insertLot(
                anyLong(), eq("L01"), anyInt(), anyString());
        verify(seedMapper, times(26)).copyOrderOperationsToLot(anyLong(), anyLong());
    }
}
