package com.machining.aps.master;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RouteLineRequest(
        @NotBlank(message = "请选择产线")
        @Size(max = 32, message = "产线编码过长")
        String lineCode
) {
}
