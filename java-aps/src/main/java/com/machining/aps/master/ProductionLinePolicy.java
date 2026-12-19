package com.machining.aps.master;

import com.machining.aps.auth.OrderDataScope;
import com.machining.aps.common.ApiException;
import org.springframework.stereotype.Component;

/**
 * 产线对象级数据范围与目标产线状态的统一入口。
 * 功能权限仍由 Controller 的 @PreAuthorize 校验，这里只负责“能否操作这条产线”。
 */
@Component
public class ProductionLinePolicy {
    private final MasterMapper masterMapper;
    private final OrderDataScope orderDataScope;

    public ProductionLinePolicy(MasterMapper masterMapper, OrderDataScope orderDataScope) {
        this.masterMapper = masterMapper;
        this.orderDataScope = orderDataScope;
    }

    public void requireAccessibleLine(String lineCode) {
        orderDataScope.requireAccessibleLine(lineCode);
    }

    /**
     * 仅在真正换线时检查目标线。提交当前线（即使后来已停用）保持原有兼容行为。
     */
    public void validateTargetChange(String currentLineCode, String targetLineCode) {
        if (targetLineCode.equals(currentLineCode)) {
            return;
        }
        LineTemplate target = masterMapper.findLineByCode(targetLineCode);
        if (target == null) {
            throw ApiException.badRequest("目标产线不存在：" + targetLineCode);
        }
        if (!target.active()) {
            throw ApiException.badRequest("目标产线已停用：" + targetLineCode);
        }
        orderDataScope.requireAccessibleLine(targetLineCode);
    }
}
