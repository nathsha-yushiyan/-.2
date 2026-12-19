package com.machining.aps.common;

import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.auth.RbacService;
import com.machining.aps.master.MasterMapper;
import com.machining.aps.master.MasterViews.EquipmentLineLink;
import com.machining.aps.master.MasterViews.PersonEquipmentLink;
import com.machining.aps.master.MasterViews.PersonRow;
import com.machining.aps.master.MasterViews.WorkGroup;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Shared line-scope checks for the M4 query modules. */
@Component
public class LineAccess {
    private final RbacService rbacService;
    private final MasterMapper masterMapper;

    public LineAccess(RbacService rbacService, MasterMapper masterMapper) {
        this.rbacService = rbacService;
        this.masterMapper = masterMapper;
    }

    public AppUserDetails requireUser() {
        return CurrentUser.details()
                .orElseThrow(() -> ApiException.unauthorized("UNAUTHORIZED", "请先登录"));
    }

    public boolean allLines(AppUserDetails user) {
        return "ALL".equals(user.dataScope());
    }

    public Set<String> lineCodes(AppUserDetails user) {
        return Set.copyOf(user.lineCodes());
    }

    public boolean canAccess(AppUserDetails user, String lineCode) {
        return rbacService.canAccessLine(user, lineCode);
    }

    public void assertCanAccess(AppUserDetails user, String lineCode) {
        if (!canAccess(user, lineCode)) {
            throw ApiException.forbidden("LINE_SCOPE_DENIED", "当前账号无权访问该产线数据");
        }
    }

    /** Includes inactive equipment so historical exception records remain protected. */
    public Map<String, Set<String>> equipmentLineIndex() {
        Map<String, Set<String>> result = new HashMap<>();
        for (EquipmentLineLink link : masterMapper.findAllEquipmentLines()) {
            if (link.lineCode() != null) {
                result.computeIfAbsent(link.equipmentCode(), ignored -> new HashSet<>())
                        .add(link.lineCode());
            }
        }
        return result;
    }

    public boolean canAccessEquipment(AppUserDetails user, String equipmentCode,
                                      Map<String, Set<String>> equipmentLines) {
        if (allLines(user)) {
            return true;
        }
        if (equipmentCode == null) {
            return false;
        }
        return equipmentLines.getOrDefault(equipmentCode, Set.of()).stream()
                .anyMatch(lineCode -> canAccess(user, lineCode));
    }

    public void assertEquipmentAccessible(AppUserDetails user, String equipmentCode) {
        if (!canAccessEquipment(user, equipmentCode, equipmentLineIndex())) {
            throw ApiException.forbidden("EQUIPMENT_LINE_SCOPE_DENIED",
                    "当前账号无权操作该设备的数据");
        }
    }

    /**
     * A person's lines are their work group line plus every line of equipment they
     * are qualified to operate. People without either mapping stay hidden for
     * non-ALL users. SELF/LINE_SELF additionally retain access to their own person row.
     */
    public Map<String, Set<String>> personLineIndex() {
        Map<String, Set<String>> result = new HashMap<>();
        var people = masterMapper.findAllPeople();
        for (PersonRow person : people) {
            result.put(person.code(), new HashSet<>());
        }
        Map<String, String> groupLines = new HashMap<>();
        for (WorkGroup group : masterMapper.findAllWorkGroups()) {
            if (group.lineCode() != null) {
                groupLines.put(group.code(), group.lineCode());
            }
        }
        for (PersonRow person : people) {
            String groupLine = groupLines.get(person.groupCode());
            if (groupLine != null) {
                result.get(person.code()).add(groupLine);
            }
        }
        Map<String, Set<String>> equipmentLines = equipmentLineIndex();
        for (PersonEquipmentLink link : masterMapper.findAllPersonEquipmentLinks()) {
            Set<String> lines = equipmentLines.get(link.equipmentCode());
            if (lines != null) {
                result.computeIfAbsent(link.personCode(), ignored -> new HashSet<>())
                        .addAll(lines);
            }
        }
        return result;
    }

    public boolean canAccessPerson(AppUserDetails user, String personCode,
                                   Map<String, Set<String>> personLines) {
        if (allLines(user)) {
            return true;
        }
        if (personCode == null) {
            return false;
        }
        boolean ownRecord = personCode.equals(user.personCode())
                && ("SELF".equals(user.dataScope()) || "LINE_SELF".equals(user.dataScope()));
        if (ownRecord) {
            return true;
        }
        return personLines.getOrDefault(personCode, Set.of()).stream()
                .anyMatch(lineCode -> canAccess(user, lineCode));
    }

    public void assertPersonAccessible(AppUserDetails user, String personCode) {
        if (!canAccessPerson(user, personCode, personLineIndex())) {
            throw ApiException.forbidden("PERSON_LINE_SCOPE_DENIED",
                    "当前账号无权操作该人员的数据");
        }
    }
}
