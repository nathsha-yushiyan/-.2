package com.machining.aps.schedule;

import com.machining.aps.schedule.SchedulePersistence.CalendarExceptionRow;
import com.machining.aps.schedule.SchedulePersistence.ChangeoverRuleRow;
import com.machining.aps.schedule.SchedulePersistence.DowntimeRow;
import com.machining.aps.schedule.SchedulePersistence.EfficiencyRow;
import com.machining.aps.schedule.SchedulePersistence.EquipmentConstraintRow;
import com.machining.aps.schedule.SchedulePersistence.LeaveRow;
import com.machining.aps.schedule.SchedulePersistence.SchedulableOperationRow;
import com.machining.aps.schedule.SchedulePersistence.ScheduleOrderRow;
import com.machining.aps.schedule.SchedulePersistence.ScheduleRunRow;
import com.machining.aps.schedule.SchedulePersistence.ScheduleTaskRow;
import com.machining.aps.schedule.SchedulePersistence.TaskLockState;
import com.machining.aps.schedule.SchedulePersistence.ResourceWindowRow;
import com.machining.aps.schedule.SchedulePersistence.ShiftRow;
import com.machining.aps.schedule.SchedulePersistence.SubstitutionRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ScheduleMapper {
    List<ScheduleOrderRow> selectSchedulableOrders();

    List<SchedulableOperationRow> selectSchedulableOperations();

    @Select("SELECT COALESCE(shipping_buffer_minutes, 0) FROM sales_order WHERE id = #{orderId}")
    Integer selectShippingBufferMinutes(@Param("orderId") long orderId);

    List<EquipmentConstraintRow> selectEquipmentConstraints();

    List<EfficiencyRow> selectEquipmentEfficiencies();

    List<ShiftRow> selectActiveShifts();

    List<CalendarExceptionRow> selectCalendarExceptions(
            @Param("fromDate") LocalDate fromDate,
            @Param("toDate") LocalDate toDate
    );

    List<SubstitutionRow> selectActiveSubstitutions();

    List<ChangeoverRuleRow> selectActiveChangeoverRules();

    List<DowntimeRow> selectDowntime();

    List<DowntimeRow> selectActiveDowntime(
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to
    );

    DowntimeRow selectDowntimeById(@Param("id") long id);

    int insertDowntime(@Param("row") DowntimeRow row, @Param("createdBy") Long createdBy);

    int cancelDowntime(@Param("id") long id);

    int endDowntime(@Param("id") long id, @Param("endAt") LocalDateTime endAt);

    List<LeaveRow> selectLeave();

    List<LeaveRow> selectActiveLeave(
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to
    );

    LeaveRow selectLeaveById(@Param("id") long id);

    int insertLeave(@Param("row") LeaveRow row, @Param("createdBy") Long createdBy);

    int cancelLeave(@Param("id") long id);

    int endLeave(@Param("id") long id, @Param("endAt") LocalDateTime endAt);

    List<ResourceWindowRow> selectActiveResourceWindows(
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to
    );

    int insertRun(@Param("row") ScheduleRunRow row);

    long lastInsertId();

    int insertTasks(@Param("tasks") List<ScheduleTaskRow> tasks);

    ScheduleRunRow selectRunById(@Param("id") long id);

    ScheduleRunRow selectLatestRun();

    ScheduleRunRow selectPublishedRun();

    ScheduleRunRow selectBaselineRun();

    List<ScheduleRunRow> selectRuns();

    List<ScheduleTaskRow> selectTasks(@Param("runId") long runId);

    ScheduleTaskRow selectTaskById(@Param("taskId") long taskId);

    TaskLockState selectLockState(
            @Param("lotId") long lotId,
            @Param("orderOperationId") long orderOperationId
    );

    TaskLockState selectLockStateForUpdate(
            @Param("lotId") long lotId,
            @Param("orderOperationId") long orderOperationId
    );

    int updateLotOperationLock(
            @Param("lotOperationId") long lotOperationId,
            @Param("locked") boolean locked
    );

    int updateOrderOperationLock(
            @Param("orderOperationId") long orderOperationId,
            @Param("locked") boolean locked
    );

    int clearPublished();

    int publishRun(@Param("id") long id, @Param("publishedAt") LocalDateTime publishedAt);

    int clearBaseline();

    int setBaseline(@Param("id") long id);
}
