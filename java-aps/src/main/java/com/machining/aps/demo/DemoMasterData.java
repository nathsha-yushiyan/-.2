package com.machining.aps.demo;

import com.machining.aps.master.LineTemplate;
import com.machining.aps.master.RouteTemplate;
import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Person;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** All names and capacities are fictional demonstration data. */
public final class DemoMasterData {
    public static final List<LineTemplate> LINES = List.of(
            new LineTemplate("flex", "精密结构件柔性机加线", "柔性机加线",
                    "三轴 / 四轴 / 五轴加工，承担支座、壳体、板类和法兰等产品族。", "#2563eb", true),
            new LineTemplate("long", "长桁与龙门加工线", "长桁龙门线",
                    "长桁、龙门及四轴精加工，承担长梁、面板和底座等产品族。", "#7c3aed", true),
            new LineTemplate("turn", "车铣复合加工线", "车铣复合线",
                    "车铣复合与三轴钻孔，承担接头、轴套等回转类产品。", "#0d9488", true)
    );

    private static final Map<String, List<String>> LINE_MEMBERSHIP = Map.of(
            "flex", List.of("M03", "M05", "M06", "M01", "M10", "M02", "M07", "M11"),
            "long", List.of("M09", "M11", "M01", "M10"),
            "turn", List.of("L05", "M03")
    );

    private DemoMasterData() {
    }

    public static List<Machine> machines() {
        List<Machine> machines = new ArrayList<>();
        add(machines, "M03", "CNC-03", "three", "small", "500×400");
        add(machines, "M05", "CNC-05", "three", "medium", "1100×600");
        add(machines, "M06", "CNC-06", "three", "medium", "800×500");
        add(machines, "M01", "CNC-01", "four", "small", "500×400");
        add(machines, "M10", "CNC-10", "four", "medium", "1100×600");
        add(machines, "M02", "CNC-02", "five", "small", "500×400");
        add(machines, "M07", "CNC-07", "five", "medium", "800×500");
        add(machines, "M09", "CNC-09", "long", "long", "6500×650");
        add(machines, "M11", "CNC-11", "large", "long", "3100×1600");
        add(machines, "L05", "L05", "lathe", "small", "中心孔46");
        add(machines, "QC1", "终检台 01", "qc", "long", "检验");
        add(machines, "QC2", "终检台 02", "qc", "long", "检验");
        return List.copyOf(machines);
    }

    public static List<Person> people(List<Machine> machines) {
        List<Person> people = new ArrayList<>();
        addPerson(people, "P01", "操作员 A", Set.of("three", "four", "five", "long", "large"), machines);
        addPerson(people, "P02", "操作员 B", Set.of("three", "four", "five"), machines);
        addPerson(people, "P03", "操作员 C", Set.of("three", "four", "long", "large"), machines);
        addPerson(people, "P04", "操作员 D", Set.of("three"), machines);
        addPerson(people, "P05", "操作员 E", Set.of("three", "four"), machines);
        addPerson(people, "P06", "操作员 F", Set.of("lathe"), machines);
        addPerson(people, "P07", "检验员 G", Set.of("qc"), machines);
        addPerson(people, "P08", "检验员 H", Set.of("qc"), machines);
        return List.copyOf(people);
    }

    public static Map<String, List<String>> allowedGroups() {
        Map<String, List<String>> result = new LinkedHashMap<>();
        result.put("three", List.of("three", "four", "large", "long", "five"));
        result.put("four", List.of("four", "five"));
        result.put("five", List.of("five"));
        result.put("long", List.of("long", "large"));
        result.put("large", List.of("large"));
        result.put("lathe", List.of("lathe"));
        result.put("qc", List.of("qc"));
        return Map.copyOf(result);
    }

    public static List<RouteTemplate> routes() {
        List<RouteTemplate> routes = new ArrayList<>();
        route(routes, "housing", "flex", "支座样件", "支座类：三轴 → 四轴 → 终检",
                op("铣基准面", "three", 90, 12), op("四轴精铣", "four", 120, 15), op("终检", "qc", 20, 1));
        route(routes, "shell", "flex", "壳体样件", "壳体类：四轴 → 五轴 → 终检",
                op("四轴粗精铣", "four", 120, 18), op("五轴型腔", "five", 90, 20), op("终检", "qc", 20, 1.2));
        route(routes, "plate", "flex", "连接板样件", "板类：三轴 → 三轴 → 终检",
                op("三轴铣面", "three", 90, 7), op("钻孔与精铣", "three", 60, 6), op("终检", "qc", 20, .8));
        route(routes, "long", "long", "长梁样件", "长梁类：长桁 → 长桁 → 终检",
                op("长桁粗铣", "long", 180, 14), op("长桁精铣", "long", 120, 10), op("终检", "qc", 25, 1));
        route(routes, "shaft", "turn", "接头样件", "接头类：车铣 → 三轴 → 终检",
                op("车铣复合", "lathe", 90, 9), op("三轴钻孔", "three", 60, 7), op("终检", "qc", 20, .8));
        route(routes, "panel", "long", "面板样件", "面板类：龙门 → 龙门 → 终检",
                op("龙门铣基准", "large", 120, 8), op("龙门精加工", "large", 180, 9), op("终检", "qc", 25, 1));
        route(routes, "base", "long", "底座样件", "底座类：龙门 → 四轴 → 终检",
                op("龙门开粗", "large", 150, 14), op("四轴精加工", "four", 120, 13), op("终检", "qc", 25, 1));
        route(routes, "sleeve", "turn", "轴套样件", "轴套类：车铣 → 终检",
                op("车削与钻孔", "lathe", 60, 5), op("终检", "qc", 20, .8));
        route(routes, "five", "flex", "五轴结构件", "五轴类：五轴 → 四轴 → 终检",
                op("五轴联动加工", "five", 120, 18), op("四轴补加工", "four", 90, 10), op("终检", "qc", 20, 1));
        route(routes, "flange", "flex", "法兰样件", "法兰类：三轴 → 终检",
                op("铣面与钻孔", "three", 90, 8), op("终检", "qc", 20, .8));
        return List.copyOf(routes);
    }

    private static void add(List<Machine> target, String code, String name, String group, String size, String spec) {
        List<String> lines = "qc".equals(group)
                ? LINES.stream().map(LineTemplate::code).toList()
                : LINE_MEMBERSHIP.entrySet().stream()
                        .filter(entry -> entry.getValue().contains(code))
                        .map(Map.Entry::getKey).toList();
        target.add(new Machine(code, name, group, spec, size, lines));
    }

    private static void addPerson(
            List<Person> target,
            String code,
            String name,
            Set<String> groups,
            List<Machine> machines
    ) {
        Set<String> equipment = machines.stream()
                .filter(machine -> groups.contains(machine.group()))
                .map(Machine::code)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        target.add(new Person(code, name, equipment));
    }

    private static RouteTemplate.OperationTemplate op(String name, String group, double setup, double unit) {
        return new RouteTemplate.OperationTemplate(0, name, group, setup, unit);
    }

    private static void route(
            List<RouteTemplate> target,
            String code,
            String line,
            String product,
            String label,
            RouteTemplate.OperationTemplate... operations
    ) {
        List<RouteTemplate.OperationTemplate> sequenced = new ArrayList<>();
        for (int i = 0; i < operations.length; i++) {
            RouteTemplate.OperationTemplate op = operations[i];
            sequenced.add(new RouteTemplate.OperationTemplate(
                    i, op.name(), op.group(), op.setupMinutes(), op.unitMinutes()));
        }
        target.add(new RouteTemplate(code, line, product, label, List.copyOf(sequenced)));
    }
}
