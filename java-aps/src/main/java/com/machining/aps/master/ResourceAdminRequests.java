package com.machining.aps.master;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/** Admin inputs for equipment, qualifications and work groups. */
public final class ResourceAdminRequests {
    private ResourceAdminRequests() {
    }

    public record EquipmentRequest(
            @NotBlank @Size(max = 32)
            @Pattern(regexp = "[A-Za-z0-9_.-]{2,32}", message = "设备编号需为 2—32 位字母、数字、点、下划线或短横线")
            String code,
            @NotBlank @Size(max = 64) String name,
            @NotBlank @Size(max = 32) String machineGroup,
            @Size(max = 128) String spec,
            @NotBlank String maxSize,
            @Min(0) @Max(20) int precisionLevel,
            @Min(1) @Max(100) int parallelCapacity,
            boolean active,
            List<String> lineCodes,
            List<@Valid GroupEfficiencyRequest> efficiencies
    ) {
    }

    public record GroupEfficiencyRequest(
            @NotBlank @Size(max = 32) String operationGroup,
            @NotNull @DecimalMin(value = "0.01") @Max(100) Double efficiency,
            @NotNull @Min(1) @Max(10000) Integer batchCapacity
    ) {
    }

    public record PersonRequest(
            @NotBlank @Size(max = 32)
            @Pattern(regexp = "[A-Za-z0-9_.-]{2,32}", message = "人员编号需为 2—32 位字母、数字、点、下划线或短横线")
            String code,
            @NotBlank @Size(max = 64) String name,
            @Size(max = 32) String skillLevel,
            @Size(max = 32) String groupCode,
            @Size(max = 64) String certificateNo,
            LocalDate certificateValidUntil,
            LocalDate independentSince,
            boolean active,
            List<String> equipmentCodes
    ) {
    }

    public record LineRequest(
            @NotBlank @Size(max = 32)
            @Pattern(regexp = "[A-Za-z0-9_.-]{2,32}", message = "产线编号需为 2—32 位字母、数字、点、下划线或短横线")
            String code,
            @NotBlank @Size(max = 128) String name,
            @NotBlank @Size(max = 64) String shortName,
            @Size(max = 512) String description,
            @NotBlank @Pattern(regexp = "#[0-9a-fA-F]{6}", message = "颜色需为 #RRGGBB 格式") String color,
            boolean active
    ) {
    }

    public record LineUpdateRequest(
            @NotBlank @Size(max = 128) String name,
            @NotBlank @Size(max = 64) String shortName,
            @Size(max = 512) String description,
            @NotBlank @Pattern(regexp = "#[0-9a-fA-F]{6}", message = "颜色需为 #RRGGBB 格式") String color,
            boolean active
    ) {
    }

    public record WorkGroupRequest(
            @NotBlank @Size(max = 32)
            @Pattern(regexp = "[A-Za-z0-9_.-]{2,32}", message = "班组编号需为 2—32 位字母、数字、点、下划线或短横线")
            String code,
            @NotBlank @Size(max = 128) String name,
            @Size(max = 32) String lineCode,
            boolean active
    ) {
    }
}
