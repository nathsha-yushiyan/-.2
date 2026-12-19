package com.machining.aps.order;

import com.machining.aps.common.PageResponse;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderDtos.DetailView;
import com.machining.aps.order.OrderDtos.SummaryRow;
import com.machining.aps.order.OrderDtos.UpdateRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
@PreAuthorize("hasAuthority('PERM_order:view')")
public class OrderController {
    private final OrderService orderService;
    private final OverdueReviewService overdueReviewService;

    public OrderController(OrderService orderService,
                           OverdueReviewService overdueReviewService) {
        this.orderService = orderService;
        this.overdueReviewService = overdueReviewService;
    }

    @GetMapping
    public PageResponse<SummaryRow> page(@ModelAttribute OrderQuery query) {
        return orderService.page(query);
    }

    @GetMapping("/{id}")
    public DetailView detail(@PathVariable long id) {
        return orderService.detail(id);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('PERM_order:edit')")
    @ResponseStatus(HttpStatus.CREATED)
    public DetailView create(@Valid @RequestBody CreateRequest request) {
        return orderService.create(request);
    }

    @PutMapping("/{id}/delivery")
    @PreAuthorize("hasAuthority('PERM_order:edit')")
    public DetailView updateDelivery(
            @PathVariable long id,
            @Valid @RequestBody UpdateRequest request
    ) {
        return orderService.updateDeliveryAndQty(id, request);
    }

    @GetMapping("/{id}/overdue-review")
    public OverdueDtos.ReviewView overdueReview(@PathVariable long id) {
        return overdueReviewService.view(id);
    }

    @PostMapping("/{id}/overdue-reviews")
    @PreAuthorize("hasAuthority('PERM_order:edit')")
    public OverdueDtos.ReviewView recordOverdueReview(
            @PathVariable long id,
            @Valid @RequestBody OverdueDtos.ReviewRequest request
    ) {
        return overdueReviewService.record(id, request);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('PERM_order:edit')")
    public DetailView cancel(
            @PathVariable long id,
            @Valid @RequestBody OrderDtos.CancelRequest request
    ) {
        return orderService.cancel(id, request);
    }

    /** #22 计划员临时调整订单工序的指定机台（排产硬约束、留审计，不回写工艺模板）。 */
    @PutMapping("/{id}/operations/{seqNo}/designated-equipment")
    @PreAuthorize("hasAuthority('PERM_schedule:edit')")
    public DetailView updateDesignatedEquipment(
            @PathVariable long id,
            @PathVariable int seqNo,
            @Valid @RequestBody OrderDtos.DesignatedEquipmentRequest request
    ) {
        return orderService.updateDesignatedEquipment(id, seqNo, request.equipmentCode());
    }
}
