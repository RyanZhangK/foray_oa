package cn.foray.oa.server.dal.dataobject.migration;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 迁移与数据质量问题 DO（表 {@code foray_migration_issue}）。
 *
 * <p>口径来源：docs/stage0-id-mapping.md 第 3 节（人员人工确认清单）与第 5 节
 * （校验结果写 issue，迁移收口以 {@code resolved = 0} 的条数为交付口径）。
 *
 * <p>一条 issue = 一行旧记录上的一处问题，因此不建唯一键：同一条旧事项可能既「缺负责人」
 * 又「枚举非法」，两条都要留痕，否则收口时会被一条覆盖掉。
 *
 * <p>{@link #resolved} 只允许由人工处理动作置位（绑定已有账号 / 新建停用账号 / 标记 dropped），
 * 迁移脚本自己<strong>永远不</strong>把 issue 标成已解决——那等于自己给自己签字。
 */
@TableName("foray_migration_issue")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayMigrationIssueDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 迁移批次号。
     */
    private String batchNo;

    /**
     * 旧表语义键。
     */
    private String legacyTable;

    /**
     * 旧记录 id；整表级问题（行数不守恒）可为空。
     */
    private String legacyId;

    /**
     * 受影响的新表名，可为空。
     */
    private String targetTable;

    /**
     * 受影响的新记录主键，可为空。
     */
    private Long targetId;

    /**
     * 问题类型，取值见 {@code ForayMigrationIssueKind}。
     */
    private String kind;

    /**
     * 问题细节：原始值、找不到的人名、差异计数等。
     */
    private String detail;

    /**
     * 是否已人工处理。
     */
    private Boolean resolved;

    /**
     * 人工处理说明（绑定到谁、为什么丢弃）。
     */
    private String resolveNote;

}