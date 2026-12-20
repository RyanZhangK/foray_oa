package cn.iocoder.yudao.module.foray.attendance.controller.admin.request;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
public class AttendanceSubmitVO {
    @NotNull @Pattern(regexp = "LEAVE|CORRECTION")
    private String type;
    @NotBlank @Size(max = 64)
    private String requestKey;
    @Positive
    private Long originalId;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime startTime;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;
    @Positive
    private Long punchId;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime punchTime;
    @Min(1) @Max(2)
    private Integer punchType;
    @NotBlank @Size(max = 255)
    private String reason;
}
