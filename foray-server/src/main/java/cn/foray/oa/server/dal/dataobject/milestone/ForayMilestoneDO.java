package cn.foray.oa.server.dal.dataobject.milestone;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Foray 里程碑 DO（表 {@code foray_milestone}）。
 *
 * <p>字段与 {@code docs/stage0-field-mapping.md} 2.3 节对应。
 * 目标时间双列（{@code targetDate} 纯日期 / {@code targetTime} 精确时刻），
 * 由 {@code timePrecision} 决定，与事项的截止精度同口径。
 */
@TableName("foray_milestone")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayMilestoneDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    /**
     * 节点类型：比赛 / 关键检查。
     */
    private String kind;

    private Long projectId;

    /**
     * 目标时刻（精确时刻精度）。
     */
    private LocalDateTime targetTime;

    /**
     * 目标日期（纯日期精度，不补时刻）。
     */
    private LocalDate targetDate;

    /**
     * 时间精度：1 纯日期 / 2 精确时刻，默认 2。
     */
    private Integer timePrecision;

    /**
     * 展示状态：1 展示 / 2 隐藏 / 3 已取消。
     */
    private Integer visibility;

    private String description;

}
