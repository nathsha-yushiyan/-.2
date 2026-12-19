package com.machining.aps.order;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface OverdueReviewMapper {

    record PublishedPlanRow(
            Long runId,
            LocalDateTime publishedAt,
            long taskCount,
            long unassignedCount,
            long lockedCount,
            long frozenCount,
            LocalDateTime lastEndAt
    ) {
    }

    record ReviewHistoryRow(
            long id,
            String decision,
            String note,
            String factsJson,
            Long reviewerId,
            String reviewerName,
            LocalDateTime createdAt
    ) {
    }

    @Select("""
            SELECT r.id AS runId,
                   r.published_at AS publishedAt,
                   COUNT(t.id) AS taskCount,
                   COUNT(CASE WHEN t.unassigned = 1 THEN 1 END) AS unassignedCount,
                   COUNT(CASE WHEN t.locked = 1 THEN 1 END) AS lockedCount,
                   COUNT(CASE WHEN t.frozen = 1 THEN 1 END) AS frozenCount,
                   MAX(t.end_at) AS lastEndAt
            FROM schedule_run r
            LEFT JOIN schedule_task t
                   ON t.run_id = r.id AND t.order_id = #{orderId}
            WHERE r.status = 'PUBLISHED'
            GROUP BY r.id, r.published_at
            ORDER BY r.published_at DESC, r.id DESC
            LIMIT 1
            """)
    PublishedPlanRow selectLatestPublishedForOrder(@Param("orderId") long orderId);

    @Select("""
            SELECT COUNT(*)
            FROM workflow_request w
            WHERE w.request_type = 'DUE_CHANGE'
              AND w.status = 'PENDING'
              AND w.entity_type = 'ORDER'
              AND w.entity_id = CAST(#{orderId} AS CHAR CHARACTER SET utf8mb4)
                  COLLATE utf8mb4_unicode_ci
            """)
    long countPendingDueChanges(@Param("orderId") long orderId);

    @Select("""
            SELECT h.id, h.decision, h.note, h.facts_json AS factsJson,
                   h.reviewer_id AS reviewerId,
                   u.display_name AS reviewerName,
                   h.created_at AS createdAt
            FROM order_overdue_review h
            LEFT JOIN app_user u ON u.id = h.reviewer_id
            WHERE h.order_id = #{orderId}
            ORDER BY h.created_at DESC, h.id DESC
            LIMIT 20
            """)
    List<ReviewHistoryRow> selectHistory(@Param("orderId") long orderId);

    @Insert("""
            INSERT INTO order_overdue_review
                (order_id, decision, note, facts_json, reviewer_id, created_at)
            VALUES
                (#{orderId}, #{decision}, #{note}, CAST(#{factsJson} AS JSON),
                 #{reviewerId}, #{createdAt})
            """)
    int insertReview(
            @Param("orderId") long orderId,
            @Param("decision") String decision,
            @Param("note") String note,
            @Param("factsJson") String factsJson,
            @Param("reviewerId") Long reviewerId,
            @Param("createdAt") LocalDateTime createdAt
    );
}
