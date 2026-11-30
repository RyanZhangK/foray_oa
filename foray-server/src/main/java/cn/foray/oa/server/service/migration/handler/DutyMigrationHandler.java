package cn.foray.oa.server.service.migration.handler;

import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceDutyDO;
import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceDutyPersonDO;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendanceDutyMapper;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendanceDutyPersonMapper;
import cn.foray.oa.server.service.migration.ForayLegacyFieldReader;
import cn.foray.oa.server.service.migration.ForayMigrationIssueKind;
import cn.foray.oa.server.service.migration.MigrationContext;
import cn.foray.oa.server.service.migration.MigrationTableHandler;
import cn.foray.oa.server.service.migration.legacy.LegacyCell;
import cn.foray.oa.server.service.migration.legacy.LegacyRecord;
import cn.foray.oa.server.service.migration.legacy.LegacyTable;
import cn.foray.oa.server.service.support.ForayGroupResolver;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * duty → foray_attendance_duty（外加 foray_attendance_duty_person）。
 *
 * <p>值日表支持两种登记方式（plan.md §2）：
 * <ul>
 *   <li><b>按具体日期</b>：{@code duty_date} 有值、{@code weekday} 为空；</li>
 *   <li><b>按星期</b>：{@code weekday} 有值（1=周一…7=周日）、{@code duty_date} 为空。</li>
 * </ul>
 * 旧表里这两列写成「周三 / 星期三 / 3 / WED」都能出现，所以这里把星期文本
 * 归一成 1~7 再落库；两列都没有的记录无法落库（既不是一次性也不是循环规则），记 {@code dropped}。
 *
 * <p>值日人员按姓名双键匹配到账号；匹配不上的人进人工清单，但**整条值日不丢**——
 * 「这周三谁值日」是团队每天要看的公共信息，不能因为一个人对不上就整条消失。
 */
@Slf4j
@Component
public class DutyMigrationHandler implements MigrationTableHandler {

    /**
     * 星期别名表：旧门户里「周一 / 星期一 / 一 / MON / monday」都出现过。
     */
    private static final Map<String, Integer> WEEKDAY_ALIASES = buildWeekdayAliases();

    @Resource
    private ForayAttendanceDutyMapper dutyMapper;

    @Resource
    private ForayAttendanceDutyPersonMapper dutyPersonMapper;

    @Resource
    private ForayLegacyFieldReader reader;

    @Resource
    private ForayGroupResolver groupResolver;

    @Override
    public LegacyTable table() {
        return LegacyTable.DUTY;
    }

    @Override
    public Long migrate(LegacyRecord record, MigrationContext ctx) {
        String legacyId = record.getRecordId();
        LocalDate dutyDate = reader.date(record, "duty_date");
        Integer weekday = resolveWeekday(reader.text(record, "weekday"));

        if (dutyDate == null && weekday == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DROPPED.getCode(), "值日既没有日期也没有星期，无法落库");
            ctx.countDropped();
            return null;
        }

        ForayAttendanceDutyDO existing = findByKey(dutyDate, weekday);
        if (existing != null) {
            syncPersons(existing.getId(), record, ctx);
            ctx.countReused();
            ctx.putResolved(table().getLegacyTable(), legacyId, existing.getId());
            return existing.getId();
        }

        ForayAttendanceDutyDO row = new ForayAttendanceDutyDO();
        row.setDutyDate(dutyDate);
        row.setWeekday(dutyDate == null ? weekday : null);
        row.setSort(reader.integer(record, "sort"));
        row.setRemark(reader.text(record, "remark"));
        dutyMapper.insert(row);
        ctx.countInserted();
        syncPersons(row.getId(), record, ctx);
        return row.getId();
    }

    /**
     * 按「日期」或「星期」找已有值日行（断点重跑窗口）。
     */
    private ForayAttendanceDutyDO findByKey(LocalDate dutyDate, Integer weekday) {
        List<ForayAttendanceDutyDO> candidates = dutyDate != null
                ? dutyMapper.selectListByDate(dutyDate)
                : dutyMapper.selectListByWeekday(weekday);
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    /**
     * 值日人员：先清后写，保证重跑不累积。匹配不上的人记 {@code user_unmatched}。
     */
    private void syncPersons(Long dutyId, LegacyRecord record, MigrationContext ctx) {
        List<ForayLegacyFieldReader.Person> persons =
                new ArrayList<>(reader.persons(record.cell("persons")));
        if (persons.isEmpty()) {
            // 旧表的「值日人员」也可能只是一列纯文本姓名
            LegacyCell cell = record.cell("persons");
            for (String name : reader.allTexts(cell)) {
                persons.add(new ForayLegacyFieldReader.Person(null, name));
            }
        }
        dutyPersonMapper.deleteByDutyId(dutyId);
        int sort = 0;
        for (ForayLegacyFieldReader.Person person : persons) {
            ForayGroupResolver.UserMatch match = groupResolver.matchUser(person);
            if (!match.matched()) {
                ctx.addIssue(table().getLegacyTable(), record.getRecordId(), "foray_attendance_duty_person", dutyId,
                        ForayMigrationIssueKind.USER_UNMATCHED.getCode(),
                        "值日人员「" + match.legacyName() + "」匹配失败（" + match.matchWay() + "），需人工绑定");
                continue;
            }
            ForayAttendanceDutyPersonDO row = new ForayAttendanceDutyPersonDO();
            row.setDutyId(dutyId);
            row.setUserId(match.userId());
            row.setSort(sort++);
            dutyPersonMapper.insert(row);
        }
    }

    /**
     * 星期文本 → 1~7；无法识别返回 null。
     */
    public static Integer resolveWeekday(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return WEEKDAY_ALIASES.get(raw.trim().toLowerCase());
    }

    private static Map<String, Integer> buildWeekdayAliases() {
        Map<String, Integer> map = new LinkedHashMap<>();
        String[] cn = {"一", "二", "三", "四", "五", "六", "日"};
        String[] en = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};
        for (int i = 0; i < cn.length; i++) {
            int weekday = i + 1;
            map.put(cn[i], weekday);
            map.put("周" + cn[i], weekday);
            map.put("星期" + cn[i], weekday);
            map.put(en[i], weekday);
            map.put(en[i] + "day", weekday);
            map.put(String.valueOf(weekday), weekday);
        }
        // 周日还有「天」的说法
        map.put("周天", 7);
        map.put("星期天", 7);
        map.put("七", 7);
        map.put("周七", 7);
        map.put("星期日", 7);
        return Map.copyOf(map);
    }

}