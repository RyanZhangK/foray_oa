package cn.foray.oa.server.service.migration.handler;

import cn.foray.oa.module.core.group.ForayGroupEnum;
import cn.foray.oa.server.service.migration.ForayLegacyFieldReader;
import cn.foray.oa.server.service.migration.ForayMigrationIssueKind;
import cn.foray.oa.server.service.migration.MigrationContext;
import cn.foray.oa.server.service.migration.MigrationTableHandler;
import cn.foray.oa.server.service.migration.legacy.LegacyRecord;
import cn.foray.oa.server.service.migration.legacy.LegacyTable;
import cn.foray.oa.server.service.support.ForayGroupResolver;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * roster（花名册）→ 人工确认清单，不写业务表。
 *
 * <p>为什么这条「表」不落库：花名册的正源是飞书通讯录，阶段 1 已经把它同步进
 * {@code system_users} / {@code system_dept}。迁移脚本在这里只做一件事——
 * <b>校对</b>：旧花名册里的人在新系统里能不能对上？
 * <ul>
 *   <li>飞书 user_id 或「唯一姓名」能对上 → 记进上下文缓存，供事项/值日/采购的人字段复用；</li>
 *   <li>对不上（重名、已离职、压根没建号）→ 记 {@code user_unmatched} 进人工确认清单，
 *       由人工决定「绑定已有账号 / 新建停用账号 / 标记 dropped」，迁移脚本自己绝不新建账号；</li>
 *   <li>旧表里写了组别但对不上的，同样记清单。</li>
 * </ul>
 *
 * <p>这样「迁移期间不批量启用新账号」（docs/stage0-id-mapping.md §3、审计 P1-10）这条约束
 * 才有落点：脚本只有登记权，没有建号权。
 */
@Slf4j
@Component
public class RosterMigrationHandler implements MigrationTableHandler {

    @Resource
    private ForayLegacyFieldReader reader;

    @Resource
    private ForayGroupResolver groupResolver;

    @Override
    public LegacyTable table() {
        return LegacyTable.ROSTER;
    }

    @Override
    public Long migrate(LegacyRecord record, MigrationContext ctx) {
        String legacyId = record.getRecordId();
        String name = reader.text(record, "name");
        String openId = reader.text(record, "feishu_user_id");

        ForayGroupResolver.UserMatch match =
                groupResolver.matchUser(new ForayLegacyFieldReader.Person(openId, name));
        if (match.matched()) {
            // 缓存起来：后面事项的 owner、采购的 purchaser、值日的人员都靠它
            ctx.putResolved(table().getLegacyTable(), legacyId, match.userId());
        } else {
            ctx.addIssue(table().getLegacyTable(), legacyId, "system_users", null,
                    ForayMigrationIssueKind.USER_UNMATCHED.getCode(),
                    "花名册「" + (name == null ? "(无名)" : name) + "」未匹配到账号（" + match.matchWay()
                            + "），需人工绑定或新建停用账号；本条不落库");
            ctx.countDropped();
        }

        for (String groupName : reader.allTexts(record.cell("group"))) {
            if (groupResolver.matchedGroup(groupName) == null) {
                ctx.addIssue(table().getLegacyTable(), legacyId, "system_dept", null,
                        ForayMigrationIssueKind.UNKNOWN_ENUM.getCode(),
                        "组别「" + groupName + "」不是五个组之一，已忽略");
            }
        }
        return match.matched() ? match.userId() : null;
    }

    /**
     * 旧花名册里的角色字样 → foray 角色编码；无法识别返回 null（由清单提示）。
     */
    public static String resolveRoleCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        return switch (trimmed) {
            case "队长", "站长", "管理员" -> "foray_admin";
            case "组长" -> "foray_leader";
            case "维护员", "运维" -> "foray_maintainer";
            case "队员", "成员" -> "foray_member";
            case "访客", "外部" -> "foray_guest";
            default -> null;
        };
    }

    /**
     * 花名册里出现的组别全集（供迁移报告展示「涉及哪些组」）。
     */
    public List<ForayGroupEnum> groupsOf(LegacyRecord record) {
        return reader.allTexts(record.cell("group")).stream()
                .map(groupResolver::matchedGroup)
                .filter(java.util.Objects::nonNull)
                .toList();
    }

}