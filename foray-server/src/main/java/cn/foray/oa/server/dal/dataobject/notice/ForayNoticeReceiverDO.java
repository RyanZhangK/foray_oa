package cn.foray.oa.server.dal.dataobject.notice;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 通知投递记录（一条通知 × 一个收件人）。
 */
@TableName("foray_notice_receiver")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayNoticeReceiverDO extends BaseDO {

    /** 待发送。 */
    public static final Integer DELIVERY_PENDING = 0;
    /** 已送达。 */
    public static final Integer DELIVERY_DELIVERED = 1;
    /** 失败。 */
    public static final Integer DELIVERY_FAILED = 2;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long noticeId;

    private Long userId;

    /**
     * 送达状态：{@link #DELIVERY_PENDING} / {@link #DELIVERY_DELIVERED} / {@link #DELIVERY_FAILED}。
     *
     * <p>本期只做站内信，站内信写入即算送达（1）。没有的外部通道（飞书/短信）
     * <b>不写假状态</b>：那些收件人压根不会出现在这张表里，通道是否可用由发布响应
     * 的 {@code pendingChannels} 明确告知前端。
     */
    private Integer deliveryStatus;

    /**
     * 失败原因（仅 {@link #DELIVERY_FAILED} 时有值），发布记录页按它聚合。
     */
    private String failReason;

    /**
     * 已读时间；null 表示未读。
     */
    private LocalDateTime readTime;

}