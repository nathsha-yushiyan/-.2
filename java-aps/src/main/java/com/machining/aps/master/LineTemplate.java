package com.machining.aps.master;

public record LineTemplate(
        String code,
        String name,
        String shortName,
        String description,
        String color,
        boolean active
) {
}
