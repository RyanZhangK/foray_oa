package cn.foray.oa.server.dal.dataobject.migration;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 旧飞书记录 id → 新主键映射 DO（表 {@code foray_legacy_id_map}）。
 *
 * <p>口径来源：docs/stage0-id-mapping.md 第 2 节。这张表是整条一次性迁移的**唯一追溯来源**——
 * 任何一条新记录都能反查它在旧飞书 Base 里的 {@code legacyTable + legacyId}，运维排查、
 * 整批回滚、上线后反向导出都靠它。
 *
 * <p>{@code (legacyTable, legacyId)} 有唯一键 {@code uk_table_legacy}，所以同一份导出重复跑时
 * 写入必须走 update 分支；业务层不允许「先查再插」，那在并发下会撞唯一键。
 *
 * <p>{@code checksum} 是旧记录规范化 JSON 的 sha256。它解决的是「迁移期间源数据被人改过」
 * 这种最难事后发现的问题：再次导入时 checksum 不一致就登记 {@code checksum_drift} issue，
 * 不静默覆盖已有映射。
 */
@TableName("foray_legacy_id_map")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayLegacyIdMapDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 旧表语义键：projects / tasks / milestones / schedule / roster / procurement / duty。
     */
    private String legacyTable;

    /**
     * 旧记录 id，飞书 {@code record_id}。
     */
    private String legacyId;

    /**
     * 新表名，例如 {@code foray_task}。
     */
    private String targetTable;

    /**
     * 新表主键。
     */
    private Long targetId;

    /**
     * 迁移批次号，便于按批回滚。
     */
    private String batchNo;

    /**
     * 旧记录规范化 JSON 的 sha256（64 位小写十六进制）。
     */
    private String checksum;

}