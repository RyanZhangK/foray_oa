package cn.foray.oa.server.service.migration.legacy;

import cn.foray.oa.module.core.business.ForayDueRule;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 构造样本生成器：按 docs/stage0-field-mapping.md 里记的**旧值形状**造数据。
 *
 * <p>存在的理由（用户在本阶段拍板第 1 条）：真实飞书导出还没到手，
 * 但迁移逻辑、校验八项、issue 清单、幂等批次都必须先跑通。拿手写的
 * {@code Map.of(...)} 造数据有两个问题：一是列名一改就散落在几十处调用里，
 * 二是脏数据（缺负责人、坏枚举、重名、金额被手改过）根本没人愿意手工造，
 * 于是「异常路径」永远没被测过。
 *
 * <p>所以这里把脏数据当**一等公民**：{@link #projects()} 等每个方法都故意掺进
 * 缺字段、未知枚举、失效关联、非法标记的记录，让迁移器在校验与 issue 清单上
 * 都至少有东西可报。样本的 id 与内容都是固定的（不用随机数），
 * 因此同一份样本连跑两次得到的 checksum 完全一致，幂等才有可观察的证据。
 *
 * <p>注意：样本里<strong>不含</strong>任何真实人名、口令或飞书应用密钥，
 * 全部是占位数据（测试 {@code tests/test_migration_identity.py} 会检查这一点）。
 */
public final class LegacySampleBuilder {

    /**
     * 样本生成器统一使用的时区：旧门户的导出脚本在东八区跑，时间戳是 epoch 毫秒。
     */
    public static final ZoneId ZONE = ForayDueRule.ZONE;

    private LegacySampleBuilder() {
    }

    /**
     * 取某张旧表的构造样本。
     */
    public static List<LegacyRecord> of(LegacyTable table) {
        return switch (table) {
            case PROJECTS -> projects();
            case ROSTER -> roster();
            case MILESTONES -> milestones();
            case SCHEDULE -> schedule();
            case TASKS -> tasks();
            case DUTY -> duty();
            case PROCUREMENT -> procurement();
        };
    }

    /**
     * 项目样本：3 条正常 + 1 条缺名称 + 1 条未知状态。
     */
    public static List<LegacyRecord> projects() {
        List<LegacyRecord> list = new ArrayList<>();
        list.add(record("recmc-proj-001", Map.of(
                "name", text("2026 赛季机械臂"),
                "desc", text("新赛季主项目"),
                "owner_group", multi("机械组"),
                "plan_start", stamp(LocalDate.of(2026, 3, 2)),
                "plan_end", stamp(LocalDate.of(2026, 7, 31)),
                "status", option("进行中"))));
        list.add(record("recmc-proj-002", Map.of(
                "name", text("2026 视觉识别"),
                "desc", text("算法组主攻"),
                "owner_group", multi("算法组"),
                "plan_start", stamp(LocalDate.of(2026, 3, 9)),
                "plan_end", stamp(LocalDate.of(2026, 8, 15)),
                "status", option("筹备中"))));
        list.add(record("recmc-proj-003", Map.of(
                "name", text("2025 遗留底盘"),
                "desc", text("上赛季收尾"),
                "owner_group", multi("机械组", "电控组"),
                "plan_start", stamp(LocalDate.of(2025, 9, 1)),
                "plan_end", stamp(LocalDate.of(2026, 1, 20)),
                "status", option("已归档"))));
        // 脏：空名称（迁移后落「(未命名)」并进清单）
        list.add(record("recmc-proj-004", Map.of(
                "name", text(""),
                "owner_group", multi("运营组"),
                "status", option("进行中"))));
        // 脏：未知状态
        list.add(record("recmc-proj-005", Map.of(
                "name", text("2026 热身赛"),
                "owner_group", multi("机械组"),
                "status", option("延期"))));
        return list;
    }

    /**
     * 花名册样本：队长 / 组长 / 队员，含一条重名与一条与账号对不上的名字。
     */
    public static List<LegacyRecord> roster() {
        List<LegacyRecord> list = new ArrayList<>();
        list.add(record("recros-001", Map.of(
                "name", text("mec001"),
                "feishu_user_id", text("ou-mech-001"),
                "group", multi("机械组"),
                "role", option("组长"))));
        list.add(record("recros-002", Map.of(
                "name", text("alg001"),
                "feishu_user_id", text("ou-alg-001"),
                "group", multi("算法组"),
                "role", option("队员"))));
        // 脏：重名，双键都命中不了唯一人
        list.add(record("recros-003", Map.of(
                "name", text("张伟"),
                "group", multi("硬件组"),
                "role", option("队员"))));
        list.add(record("recros-004", Map.of(
                "name", text("张伟"),
                "feishu_user_id", text("ou-hw-002"),
                "group", multi("硬件组"),
                "role", option("队员"))));
        // 脏：旧表里挂着但系统里没有这个账号
        list.add(record("recros-005", Map.of(
                "name", text("已离职的同学"),
                "feishu_user_id", text("ou-gone-001"),
                "group", multi("运营组"),
                "role", option("队员"))));
        return list;
    }

    /**
     * 里程碑样本：带一条指向不存在项目的记录。
     */
    public static List<LegacyRecord> milestones() {
        List<LegacyRecord> list = new ArrayList<>();
        list.add(record("recms-001", Map.of(
                "name", text("机械结构冻结"),
                "project", link("recmc-proj-001"),
                "target", stamp(LocalDate.of(2026, 4, 30)),
                "kind", option("关键检查"),
                "visibility", option("展示"))));
        list.add(record("recms-002", Map.of(
                "name", text("视觉调通"),
                "project", link("recmc-proj-002"),
                "target", stamp(LocalDate.of(2026, 5, 20)),
                "kind", option("比赛节点"),
                "visibility", option("展示"))));
        // 脏：关联到不存在的项目
        list.add(record("recms-003", Map.of(
                "name", text("淘汰赛"),
                "project", link("recmc-proj-999"),
                "target", stamp(LocalDate.of(2026, 7, 1)),
                "kind", option("比赛节点"))));
        return list;
    }

    /**
     * 日程样本：含别名状态「待进行」与跨天日程。
     */
    public static List<LegacyRecord> schedule() {
        List<LegacyRecord> list = new ArrayList<>();
        list.add(record("recsch-001", Map.of(
                "name", text("周会"),
                "start", stamp(LocalDateTime.of(2026, 3, 10, 19, 0)),
                "end", stamp(LocalDateTime.of(2026, 3, 10, 20, 30)),
                "all_day", bool(false),
                "kind", option("例会"),
                "location", text("机械间"),
                "status", option("正常"))));
        list.add(record("recsch-002", Map.of(
                "name", text("通宵联调"),
                "start", stamp(LocalDateTime.of(2026, 3, 14, 20, 0)),
                "end", stamp(LocalDateTime.of(2026, 3, 15, 6, 0)),
                "all_day", bool(false),
                "kind", option("加练"),
                "status", option("待进行"))));
        // 脏：结束早于开始
        list.add(record("recsch-003", Map.of(
                "name", text("填错的日程"),
                "start", stamp(LocalDateTime.of(2026, 3, 20, 10, 0)),
                "end", stamp(LocalDateTime.of(2026, 3, 20, 9, 0)),
                "kind", option("其他"),
                "status", option("正常"))));
        return list;
    }

    /**
     * 事项样本：正常、待验收别名、缺负责人、多项目、纯日期截止。
     */
    public static List<LegacyRecord> tasks() {
        List<LegacyRecord> list = new ArrayList<>();
        list.add(record("rectask-001", Map.of(
                "name", text("舵机选型"),
                "project", link("recmc-proj-001"),
                "owner_group", multi("机械组"),
                "owner", person("mec001", "ou-mech-001"),
                "priority", option("P1"),
                "exec_status", option("进行中"),
                "due", stamp(LocalDateTime.of(2026, 3, 25, 18, 0)),
                "due_precision", option("精确时刻"))));
        // 脏/别名：待验收 —— 迁移后 exec_status=1 且 accept_result 为空
        list.add(record("rectask-002", Map.of(
                "name", text("图像采集卡调试"),
                "project", link("recmc-proj-002"),
                "owner_group", multi("算法组"),
                "owner", person("alg001", "ou-alg-001"),
                "priority", option("P0"),
                "exec_status", option("待验收"),
                "due", stamp(LocalDate.of(2026, 4, 1)),
                "due_precision", option("纯日期"))));
        // 脏：没有负责人
        list.add(record("rectask-003", Map.of(
                "name", text("线束整理"),
                "project", link("recmc-proj-001"),
                "owner_group", multi("电控组"),
                "exec_status", option("未开始"))));
        // 脏：多项目（首项为主项目，其余进 foray_task_extra_project）
        list.add(record("rectask-004", Map.of(
                "name", text("底盘走线"),
                "project", link("recmc-proj-001", "recmc-proj-003"),
                "owner_group", multi("机械组", "电控组"),
                "owner", person("mec001", "ou-mech-001"),
                "exec_status", option("已完成"),
                "accept_result", option("通过"))));
        // 脏：完成判定与验收结论互相矛盾（旧库里两个下拉框各填各的，没人校验）
        // 原样迁进去会变成 exec_status=1 而 final_status=3：看板算它已完成，
        // 事项列表把它列在进行中。迁移器按 plan.md:36 以验收结论为准归一，并记 issue。
        list.add(record("rectask-006", Map.of(
                "name", text("矛盾事项-进行中却通过了"),
                "project", link("recmc-proj-001"),
                "owner_group", multi("机械组"),
                "owner", person("mec001", "ou-mech-001"),
                "priority", option("P2"),
                "exec_status", option("进行中"),
                "accept_result", option("通过"))));
        // 脏：非法标记（旧系统自己判过）
        list.add(new LegacyRecord("rectask-005", fields(
                "name", text("电机测试"),
                "project", link("recmc-proj-999"),
                "owner_group", multi("硬件组"),
                "exec_status", option("受阻")), true, "缺少阻塞说明"));
        return list;
    }

    /**
     * 值日样本：既按日期又按星期，且星期写成别名。
     */
    public static List<LegacyRecord> duty() {
        List<LegacyRecord> list = new ArrayList<>();
        list.add(record("recduty-001", Map.of(
                "duty_date", stamp(LocalDate.of(2026, 3, 11)),
                "persons", people("mec001"), 
                "remark", text("加练日调整"))));
        list.add(record("recduty-002", Map.of(
                "weekday", option("周三"),
                "persons", people("alg001"),
                "remark", text("每周三"))));
        // 脏：既没日期也没星期
        list.add(record("recduty-003", Map.of(
                "persons", people("mec001"),
                "remark", text("漏填日期"))));
        return list;
    }

    /**
     * 采购单样本：正常、金额被手改、未知分类、缺分类。
     */
    public static List<LegacyRecord> procurement() {
        List<LegacyRecord> list = new ArrayList<>();
        list.add(record("recproc-001", Map.of(
                "name", text("42 步进电机"),
                "season", option("2026赛季"),
                "category1", option("电机"),
                "category2", option("步进电机"),
                "quantity", number("4"),
                "unit_price", number("128.5"),
                "purpose", text("底盘驱动"),
                "leader_approval", bool(true))));
        // 脏：旧表里总价被手改过
        list.add(record("recproc-002", Map.of(
                "name", text("联轴器"),
                "season", option("2026赛季"),
                "category1", option("标准件"),
                "category2", option("联轴器"),
                "quantity", number("10"),
                "unit_price", number("35"),
                "total_price", number("300"),
                "purpose", text("传动"))) );
        // 脏：未知一级分类
        list.add(record("recproc-003", Map.of(
                "name", text("3D 打印外壳"),
                "season", option("2026赛季"),
                "category1", option("结构件"),
                "quantity", number("1"),
                "unit_price", number("200"))));
        return list;
    }

    // ==================== 构造工具 ====================

    private static LegacyRecord record(String recordId, Map<String, LegacyCell> fields) {
        return new LegacyRecord(recordId, fields, false, null);
    }

    private static Map<String, LegacyCell> fields(Object... pairs) {
        Map<String, LegacyCell> map = new TreeMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(String.valueOf(pairs[i]), (LegacyCell) pairs[i + 1]);
        }
        return map;
    }

    /** 文本单元格。 */
    public static LegacyCell text(String value) {
        return LegacyCell.text(value);
    }

    /** 单选：旧导出是选项名数组，这里取首项的文本。 */
    public static LegacyCell option(String value) {
        return LegacyCell.text(value);
    }

    /** 多选：旧导出是选项名数组。 */
    public static LegacyCell multi(String... values) {
        List<LegacyCell> items = new ArrayList<>();
        for (String value : values) {
            items.add(LegacyCell.text(value));
        }
        return LegacyCell.list(items);
    }

    /** 数字：旧导出里数字列常被写成字符串。 */
    public static LegacyCell number(String value) {
        return LegacyCell.text(value);
    }

    /** 布尔。 */
    public static LegacyCell bool(boolean value) {
        return LegacyCell.text(Boolean.toString(value));
    }

    /** 纯日期 → epoch 毫秒（当天 00:00，东八区）。 */
    public static LegacyCell stamp(LocalDate date) {
        return LegacyCell.text(String.valueOf(date.atStartOfDay(ZONE).toInstant().toEpochMilli()));
    }

    /** 精确时刻 → epoch 毫秒（东八区）。 */
    public static LegacyCell stamp(LocalDateTime time) {
        return LegacyCell.text(String.valueOf(time.atZone(ZONE).toInstant().toEpochMilli()));
    }

    /** 关联：旧导出是 {@code [{table_id, record_ids}]}。 */
    public static LegacyCell link(String... recordIds) {
        List<LegacyCell> ids = new ArrayList<>();
        for (String recordId : recordIds) {
            ids.add(LegacyCell.text(recordId));
        }
        Map<String, LegacyCell> entry = new TreeMap<>();
        entry.put("table_id", LegacyCell.text("tbl-sample"));
        entry.put("record_ids", LegacyCell.list(ids));
        return LegacyCell.list(List.of(LegacyCell.map(entry)));
    }

    /** 人员：旧导出是 {@code [{id, name}]}。 */
    public static LegacyCell person(String name, String openId) {
        Map<String, LegacyCell> entry = new TreeMap<>();
        entry.put("id", LegacyCell.text(openId));
        entry.put("name", LegacyCell.text(name));
        return LegacyCell.list(List.of(LegacyCell.map(entry)));
    }

    /** 人员列表（值日表）。 */
    public static LegacyCell people(String... names) {
        List<LegacyCell> items = new ArrayList<>();
        for (String name : names) {
            items.add(LegacyCell.map(Map.of("id", LegacyCell.text("ou-" + name), "name", LegacyCell.text(name))));
        }
        return LegacyCell.list(items);
    }

}