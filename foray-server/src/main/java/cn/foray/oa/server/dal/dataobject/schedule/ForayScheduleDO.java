package cn.foray.oa.server.dal.dataobject.schedule;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * Foray 日程 DO（表 {@code foray_schedule}）。
 *
 * <p><b>状态只有两个取值</b>：1 正常 / 2 已取消。「待进行 / 进行中 / 已结束」
 * 是新数据源（飞书公共日程）给的别名，源端归一为「正常」，
 * 运行时由开始/结束时间派生，**不落库**（字段对照表 2.4）。
 */
@TableName("foray_schedule")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayScheduleDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    /**
     * 开始时间（必填）。
     */
    private LocalDateTime startTime;

    /**
     * 结束时间，可为空（瞬时日程）。
     */
    private LocalDateTime endTime;

    /**
     * 是否全天。全天时不显示时刻。
     */
    private Boolean allDay;

    /**
     * 活动类型：例会 / 联调 / 测试 / 训练 / 检查 / 比赛 / 运营活动 / 其他。
     */
    private String kind;

    private String location;

    private Long projectId;

    private String description;

    /**
     * 状态：1 正常 / 2 已取消。
     */
    private Integer status;

    /**
     * 来源：旧飞书记录编号；NULL 表示新系统内新建。
     *
     * <p>与 foray_legacy_id_map 的分工：那张表回答「这条旧记录迁成了谁」，这一列回答
     * 「这一行是不是迁来的」。旧门户只读窗口做差异回查时两者都要用。
     *
     * <p>这一列由迁移器写入，且只在插入时写、更新时不动——见各 MigrationHandler 的注释。
     */
    private String legacyId;

}
