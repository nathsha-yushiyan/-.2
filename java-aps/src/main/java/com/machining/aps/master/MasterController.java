package com.machining.aps.master;

import com.machining.aps.master.MasterViews.ResourceDirectory;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/master")
public class MasterController {
    private final MasterService masterService;

    public MasterController(MasterService masterService) {
        this.masterService = masterService;
    }

    @GetMapping("/lines")
    @PreAuthorize("hasAuthority('PERM_master:view')")
    public List<LineTemplate> lines() {
        return masterService.lines();
    }

    @GetMapping("/routes")
    @PreAuthorize("hasAuthority('PERM_master:view')")
    public List<RouteTemplate> routes(@RequestParam(required = false) String lineCode) {
        return masterService.routes(lineCode);
    }

    @GetMapping("/order-form")
    @PreAuthorize("hasAnyAuthority('PERM_master:view', 'PERM_order:edit')")
    public OrderForm orderForm(@RequestParam(required = false) String lineCode) {
        return new OrderForm(masterService.lines(), masterService.routes(lineCode));
    }

    @GetMapping("/resources")
    @PreAuthorize("!#includeInactive or hasAuthority('PERM_master:edit')")
    public ResourceDirectory resources(
            @RequestParam(defaultValue = "false") boolean includeInactive) {
        return masterService.resources(includeInactive);
    }

    @PostMapping("/lines")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public ResourceDirectory createLine(
            @Valid @RequestBody ResourceAdminRequests.LineRequest request) {
        return masterService.createLine(request);
    }

    @PutMapping("/lines/{code}")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public ResourceDirectory updateLine(
            @PathVariable String code,
            @Valid @RequestBody ResourceAdminRequests.LineUpdateRequest request) {
        return masterService.updateLine(code, request);
    }

    @PostMapping("/equipment")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public ResourceDirectory createEquipment(
            @Valid @RequestBody ResourceAdminRequests.EquipmentRequest request) {
        return masterService.createEquipment(request);
    }

    @PutMapping("/equipment/{code}")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public ResourceDirectory updateEquipment(
            @PathVariable String code,
            @Valid @RequestBody ResourceAdminRequests.EquipmentRequest request) {
        return masterService.updateEquipment(code, request);
    }

    @PostMapping("/people")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public ResourceDirectory createPerson(
            @Valid @RequestBody ResourceAdminRequests.PersonRequest request) {
        return masterService.createPerson(request);
    }

    @PutMapping("/people/{code}")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public ResourceDirectory updatePerson(
            @PathVariable String code,
            @Valid @RequestBody ResourceAdminRequests.PersonRequest request) {
        return masterService.updatePerson(code, request);
    }

    @PostMapping("/work-groups")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public ResourceDirectory createWorkGroup(
            @Valid @RequestBody ResourceAdminRequests.WorkGroupRequest request) {
        return masterService.createWorkGroup(request);
    }

    @PutMapping("/work-groups/{code}")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public ResourceDirectory updateWorkGroup(
            @PathVariable String code,
            @Valid @RequestBody ResourceAdminRequests.WorkGroupRequest request) {
        return masterService.updateWorkGroup(code, request);
    }

    @GetMapping("/changeover-rules")
    @PreAuthorize("!#includeInactive or hasAuthority('PERM_master:edit')")
    public List<ChangeoverRuleDtos.RuleView> changeoverRules(
            @RequestParam(defaultValue = "false") boolean includeInactive) {
        return masterService.changeoverRules(includeInactive);
    }

    @PostMapping("/changeover-rules")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public ChangeoverRuleDtos.RuleView createChangeoverRule(
            @Valid @RequestBody ChangeoverRuleDtos.RuleRequest request) {
        return masterService.createChangeoverRule(request);
    }

    @PutMapping("/changeover-rules/{id}")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public ChangeoverRuleDtos.RuleView updateChangeoverRule(
            @PathVariable long id,
            @Valid @RequestBody ChangeoverRuleDtos.RuleRequest request) {
        return masterService.updateChangeoverRule(id, request);
    }

    @PutMapping("/routes/{code}/line")
    @PreAuthorize("hasAuthority('PERM_master:edit')")
    public RouteTemplate updateRouteLine(
            @PathVariable String code,
            @Valid @RequestBody RouteLineRequest request
    ) {
        return masterService.updateRouteLine(code, request);
    }

    @PutMapping("/routes/{code}/hours")
    @PreAuthorize("hasAuthority('PERM_process:edit')")
    public RouteTemplate updateRouteHours(
            @PathVariable String code,
            @Valid @RequestBody RouteHoursRequest request
    ) {
        return masterService.updateRouteHours(code, request);
    }

    public record OrderForm(List<LineTemplate> lines, List<RouteTemplate> routes) {
    }
}
