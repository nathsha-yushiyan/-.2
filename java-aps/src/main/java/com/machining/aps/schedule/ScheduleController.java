package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleDtos.DetailView;
import com.machining.aps.schedule.ScheduleDtos.PreviewRequest;
import com.machining.aps.schedule.ScheduleDtos.PublishRequest;
import com.machining.aps.schedule.ScheduleDtos.RunView;
import com.machining.aps.schedule.ScheduleDtos.TaskLockRequest;
import com.machining.aps.schedule.ScheduleDtos.TaskLockView;
import com.machining.aps.schedule.ScheduleModels.Comparison;
import com.machining.aps.schedule.ScheduleScenarioDtos.ScenarioOptionsView;
import com.machining.aps.schedule.ScheduleScenarioDtos.ScenarioRequest;
import com.machining.aps.schedule.ScheduleScenarioDtos.ScenarioResultView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/schedule")
@PreAuthorize("hasAuthority('PERM_schedule:view')")
public class ScheduleController {
    private final ScheduleService scheduleService;

    public ScheduleController(ScheduleService scheduleService) {
        this.scheduleService = scheduleService;
    }

    @PostMapping("/preview")
    @PreAuthorize("hasAuthority('PERM_schedule:edit')")
    @ResponseStatus(HttpStatus.CREATED)
    public DetailView preview(@Valid @RequestBody(required = false) PreviewRequest request) {
        return scheduleService.preview(request == null ? new PreviewRequest(null, null, null) : request);
    }

    @GetMapping("/scenario/options")
    @PreAuthorize("hasAuthority('PERM_schedule:edit')")
    public ScenarioOptionsView scenarioOptions() {
        return scheduleService.scenarioOptions();
    }

    @PostMapping("/scenario")
    @PreAuthorize("hasAuthority('PERM_schedule:edit')")
    public ScenarioResultView simulateScenario(@Valid @RequestBody ScenarioRequest request) {
        return scheduleService.simulateScenario(request);
    }

    @GetMapping("/runs")
    public List<RunView> runs() {
        return scheduleService.runs();
    }

    @GetMapping("/runs/latest")
    public DetailView latest() {
        return scheduleService.latest();
    }

    @GetMapping("/runs/{id}")
    public DetailView run(@PathVariable long id) {
        return scheduleService.run(id);
    }

    @GetMapping("/current")
    public DetailView current() {
        return scheduleService.currentPublished();
    }

    @GetMapping("/compare")
    public Comparison compare(@RequestParam long baseRunId, @RequestParam long currentRunId) {
        return scheduleService.compare(baseRunId, currentRunId);
    }

    @GetMapping("/tasks/{taskId}/lock-state")
    public TaskLockView lockState(@PathVariable long taskId) {
        return scheduleService.taskLockState(taskId);
    }

    @PostMapping("/tasks/{taskId}/lock")
    @PreAuthorize("hasAuthority('PERM_schedule:edit')")
    public TaskLockView lockTask(@PathVariable long taskId,
                                 @Valid @RequestBody TaskLockRequest request) {
        return scheduleService.setTaskLocked(taskId, request, true);
    }

    @PostMapping("/tasks/{taskId}/unlock")
    @PreAuthorize("hasAuthority('PERM_schedule:edit')")
    public TaskLockView unlockTask(@PathVariable long taskId,
                                   @Valid @RequestBody TaskLockRequest request) {
        return scheduleService.setTaskLocked(taskId, request, false);
    }

    @PostMapping("/runs/{id}/publish")
    @PreAuthorize("hasAuthority('PERM_schedule:publish')")
    public DetailView publish(@PathVariable long id,
                              @RequestBody(required = false) PublishRequest request) {
        boolean acknowledgeUnassigned = request != null
                && Boolean.TRUE.equals(request.acknowledgeUnassigned());
        return scheduleService.publish(id, acknowledgeUnassigned);
    }

    @PostMapping("/runs/{id}/baseline")
    @PreAuthorize("hasAuthority('PERM_schedule:edit')")
    public DetailView baseline(@PathVariable long id) {
        return scheduleService.setBaseline(id);
    }
}
