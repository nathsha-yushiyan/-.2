package com.machining.aps.workflow;

import com.machining.aps.workflow.PlanWorkflowDtos.ApprovalView;
import com.machining.aps.workflow.PlanWorkflowDtos.PlanRunView;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface PlanWorkflowMapper {
    @Select("""
            SELECT id, status, flow_status AS flowStatus, note, created_by AS createdBy,
                   created_at AS createdAt, submitted_at AS submittedAt,
                   approved_at AS approvedAt, signed_at AS signedAt, published_at AS publishedAt
            FROM schedule_run
            WHERE id = #{runId}
            """)
    PlanRunView findRun(@Param("runId") long runId);

    @Select("""
            SELECT id, status, flow_status AS flowStatus, note, created_by AS createdBy,
                   created_at AS createdAt, submitted_at AS submittedAt,
                   approved_at AS approvedAt, signed_at AS signedAt, published_at AS publishedAt
            FROM schedule_run
            ORDER BY id DESC
            LIMIT 100
            """)
    List<PlanRunView> findRecentRuns();

    @Select("""
            SELECT DISTINCT o.line_code
            FROM schedule_task st
            JOIN sales_order o ON o.id = st.order_id
            WHERE st.run_id = #{runId}
            ORDER BY o.line_code
            """)
    List<String> findRunLineCodes(@Param("runId") long runId);

    @Select("""
            SELECT id, run_id AS runId, node, status, line_code AS lineCode,
                   comment, requested_by AS requestedBy,
                   (SELECT requester.display_name FROM app_user requester
                    WHERE requester.id = requested_by) AS requestedByName,
                   acted_by AS actedBy,
                   (SELECT actor.display_name FROM app_user actor
                    WHERE actor.id = acted_by) AS actedByName,
                   requested_at AS requestedAt, acted_at AS actedAt
            FROM plan_approval
            WHERE run_id = #{runId}
            ORDER BY id
            """)
    List<ApprovalView> findApprovals(@Param("runId") long runId);

    @Select("""
            SELECT id, run_id AS runId, node, status, line_code AS lineCode,
                   comment, requested_by AS requestedBy,
                   (SELECT requester.display_name FROM app_user requester
                    WHERE requester.id = requested_by) AS requestedByName,
                   acted_by AS actedBy,
                   (SELECT actor.display_name FROM app_user actor
                    WHERE actor.id = acted_by) AS actedByName,
                   requested_at AS requestedAt, acted_at AS actedAt
            FROM plan_approval
            WHERE run_id = #{runId} AND node = 'APPROVE' AND status = 'PENDING'
            ORDER BY id DESC
            LIMIT 1
            """)
    ApprovalView findPendingApproval(@Param("runId") long runId);

    @Select("""
            SELECT id, run_id AS runId, node, status, line_code AS lineCode,
                   comment, requested_by AS requestedBy,
                   (SELECT requester.display_name FROM app_user requester
                    WHERE requester.id = requested_by) AS requestedByName,
                   acted_by AS actedBy,
                   (SELECT actor.display_name FROM app_user actor
                    WHERE actor.id = acted_by) AS actedByName,
                   requested_at AS requestedAt, acted_at AS actedAt
            FROM plan_approval
            WHERE run_id = #{runId} AND node = 'SUBMIT'
            ORDER BY id DESC
            LIMIT 1
            """)
    ApprovalView findLatestSubmission(@Param("runId") long runId);

    @Select("""
            <script>
            SELECT id, run_id AS runId, node, status, line_code AS lineCode,
                   comment, requested_by AS requestedBy,
                   (SELECT requester.display_name FROM app_user requester
                    WHERE requester.id = requested_by) AS requestedByName,
                   acted_by AS actedBy,
                   (SELECT actor.display_name FROM app_user actor
                    WHERE actor.id = acted_by) AS actedByName,
                   requested_at AS requestedAt, acted_at AS actedAt
            FROM plan_approval
            WHERE run_id = #{runId} AND node = 'SIGN' AND status = 'PENDING'
            <choose>
                <when test="lineCode == null">AND line_code IS NULL</when>
                <otherwise>AND line_code = #{lineCode}</otherwise>
            </choose>
            ORDER BY id DESC
            LIMIT 1
            </script>
            """)
    ApprovalView findPendingSign(@Param("runId") long runId, @Param("lineCode") String lineCode);

    @Select("""
            SELECT COUNT(*) FROM plan_approval
            WHERE run_id = #{runId} AND node = 'SIGN' AND status = 'PENDING'
            """)
    int countPendingSigns(@Param("runId") long runId);

    @org.apache.ibatis.annotations.Insert("""
            INSERT INTO plan_approval
                (run_id, node, status, line_code, comment, requested_by, acted_by,
                 requested_at, acted_at)
            VALUES
                (#{runId}, #{node}, #{status}, #{lineCode,jdbcType=VARCHAR}, #{comment,jdbcType=VARCHAR},
                 #{requestedBy}, #{actedBy}, #{requestedAt}, #{actedAt})
            """)
    int insertApproval(@Param("runId") long runId,
                       @Param("node") String node,
                       @Param("status") String status,
                       @Param("lineCode") String lineCode,
                       @Param("comment") String comment,
                       @Param("requestedBy") Long requestedBy,
                       @Param("actedBy") Long actedBy,
                       @Param("requestedAt") LocalDateTime requestedAt,
                       @Param("actedAt") LocalDateTime actedAt);

    @Update("""
            UPDATE plan_approval
            SET status = #{status}, comment = #{comment}, acted_by = #{actedBy}, acted_at = #{actedAt}
            WHERE id = #{id} AND status = 'PENDING'
            """)
    int decidePending(@Param("id") long id,
                      @Param("status") String status,
                      @Param("comment") String comment,
                      @Param("actedBy") long actedBy,
                      @Param("actedAt") LocalDateTime actedAt);

    @Update("UPDATE schedule_run SET flow_status = #{flowStatus} WHERE id = #{runId}")
    int updateFlowStatus(@Param("runId") long runId, @Param("flowStatus") String flowStatus);

    @Update("UPDATE schedule_run SET submitted_at = #{at} WHERE id = #{runId}")
    int markSubmitted(@Param("runId") long runId, @Param("at") LocalDateTime at);

    @Update("UPDATE schedule_run SET approved_at = #{at} WHERE id = #{runId}")
    int markApproved(@Param("runId") long runId, @Param("at") LocalDateTime at);

    @Update("UPDATE schedule_run SET signed_at = #{at} WHERE id = #{runId}")
    int markSigned(@Param("runId") long runId, @Param("at") LocalDateTime at);

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM app_user u
            WHERE u.active = 1
              AND NOT EXISTS (
                  SELECT 1 FROM user_permission_override d
                  WHERE d.user_id = u.id AND d.permission_code = #{permissionCode}
                    AND d.effect = 'DENY'
              )
              <if test="excludeUserId != null">AND u.id != #{excludeUserId}</if>
              AND (
                  EXISTS (SELECT 1 FROM role_permission rp
                           WHERE rp.role = u.role AND rp.permission_code = #{permissionCode})
                  OR EXISTS (SELECT 1 FROM user_position up
                             JOIN position_permission pp ON pp.position_code = up.position_code
                             JOIN position_template pt ON pt.code = up.position_code AND pt.active = 1
                             WHERE up.user_id = u.id AND pp.permission_code = #{permissionCode})
                  OR EXISTS (SELECT 1 FROM user_permission_override a
                             WHERE a.user_id = u.id AND a.permission_code = #{permissionCode}
                               AND a.effect = 'ALLOW')
              )
              <choose>
                  <when test="allLines">
                      AND (
                          u.data_scope = 'ALL'
                          <if test="!lineCodes.isEmpty()">
                              OR (
                                  u.data_scope IN ('LINE', 'LINE_SELF')
                                  <foreach collection="lineCodes" item="lineCode">
                                      AND EXISTS (
                                          SELECT 1 FROM user_line_scope uls
                                          WHERE uls.user_id = u.id
                                            AND uls.line_code = #{lineCode,jdbcType=VARCHAR}
                                      )
                                  </foreach>
                              )
                          </if>
                      )
                  </when>
                  <otherwise>
                      AND (
                          u.data_scope = 'ALL'
                          <foreach collection="lineCodes" item="lineCode">
                              OR (
                                  u.data_scope IN ('LINE', 'LINE_SELF')
                                  AND EXISTS (
                                      SELECT 1 FROM user_line_scope uls
                                      WHERE uls.user_id = u.id
                                        AND uls.line_code = #{lineCode,jdbcType=VARCHAR}
                                  )
                              )
                          </foreach>
                      )
                  </otherwise>
              </choose>
            </script>
            """)
    int countAvailablePermissionHolders(@Param("permissionCode") String permissionCode,
                                         @Param("lineCodes") List<String> lineCodes,
                                         @Param("allLines") boolean allLines,
                                         @Param("excludeUserId") Long excludeUserId);
}
