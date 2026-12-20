package cn.iocoder.yudao.module.system.controller.admin.notice.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "管理后台 - 通知公告创建/修改 Request VO")
@Data
public class NoticeSaveReqVO {

    @Schema(description = "岗位公告编号", example = "1024")
    private Long id;

    @Schema(description = "公告标题", requiredMode = Schema.RequiredMode.REQUIRED, example = "小博主")
    @NotBlank(message = "公告标题不能为空")
    @Size(max = 50, message = "公告标题不能超过50个字符")
    private String title;

    @Schema(description = "公告类型", requiredMode = Schema.RequiredMode.REQUIRED, example = "小博主")
    @NotNull(message = "公告类型不能为空")
    private Integer type;

    @Schema(description = "公告内容", requiredMode = Schema.RequiredMode.REQUIRED, example = "半生编码")
    private String content;

    @Schema(description = "状态，参见 CommonStatusEnum 枚举类", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Integer status;

    private Boolean important;
    private Boolean pinned;
    private java.time.LocalDateTime publishAt;
    /** 反序列化时记录 publishAt 是否出现：省略=保留原定时，显式 null=清空，非空=设置。序列化忽略。 */
    private boolean publishAtProvided;
    private java.util.List<Long> fileIds;

    @JsonSetter("publishAt")
    public void setPublishAt(java.time.LocalDateTime publishAt) {
        this.publishAt = publishAt;
        this.publishAtProvided = true;
    }

    @JsonIgnore
    public boolean isPublishAtProvided() {
        return publishAtProvided;
    }

    @JsonIgnore
    public void setPublishAtProvided(boolean publishAtProvided) {
        this.publishAtProvided = publishAtProvided;
    }
}
