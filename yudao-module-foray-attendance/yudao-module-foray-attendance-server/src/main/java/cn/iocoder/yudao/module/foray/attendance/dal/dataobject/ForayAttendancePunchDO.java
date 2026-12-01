package cn.iocoder.yudao.module.foray.attendance.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 打卡记录 DO（{@code foray_attendance_punch}）。
 *
 * <p>一行就是<b>一次打卡事件</b>，不是一段会话：签到和签退各占一行，时长由
 * {@code ForayAttendanceCalculator} 配对现算。这样更正某一次签退时只在原行上追加一条新记录，
 * 指纹随之变化，周结算才会追加新版本——旧版本永久可查。
 *
 * <p>两把幂等锁：{@code client_request_id} 保证同一请求重放只落一行；
 * {@code (user_id, punch_time, punch_type)} 防同一秒的重复点击。层序是「应用层先查 → 唯一键兜底」。
 *
 * <p><b>审计字段</b>：{@code creator} 由框架自动填入当前登录用户，这就是「谁按下的这一下」的凭据，
 * 也是禁止替他人打卡的兜底（{@code user_id} 只从登录态取，不接受前端传入）。
 */
@TableName("foray_attendance_punch")
@KeySequence("foray_attendance_punch_seq") // 用于 Oracle、PostgreSQL、Kingbase、DB2、H2 数据库的主键自增
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendancePunchDO extends BaseDO {

    /**
     * 编号
     */
    @TableId(type = IdType.AUTO)
    private Long id;
    /**
     * 用户编号（只从登录态取，禁止前端传入）
     */
    private Long userId;
    /**
     * 打卡时刻（北京时间墙上时间）
     */
    private LocalDateTime punchTime;
    /**
     * 打卡类型，见 {@code ForayAttendancePunchTypeEnum}：1 签到 / 2 签退
     */
    private Integer punchType;
    /**
     * 来源，见 {@code ForayAttendancePunchSourceEnum}：1 Web / 2 移动端 / 3 更正 / 4 导入
     */
    private Integer source;
    /**
     * 打卡时使用的设备标识（可选）
     */
    private String deviceId;
    /**
     * 客户端请求号，用于幂等重放
     */
    private String clientRequestId;
    /**
     * 被更正的原始打卡编号（本行是 correction 时非空）
     */
    private Long correctedFromId;
    /**
     * 更正说明
     */
    private String correctionNote;
    /**
     * 状态，见 {@code ForayAttendancePunchStatusEnum}：0 正常 / 1 已作废
     */
    private Integer status;

}