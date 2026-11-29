package cn.foray.oa.module.core.group.dto;

import cn.foray.oa.module.core.group.ForayGroupEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * 按组菜单可见性 Response DTO。
 *
 * <p>契约说明（前端 {@code web/src/portal/nav.ts} 直接消费）：
 * <ul>
 *   <li>{@code viewableGroups} 是「这个人能看到哪些组的数据」，由组成员关系决定；</li>
 *   <li>{@code menus} 是「这个人能看到哪些页面」，由 yudao 的角色 + 组口径共同决定；</li>
 *   <li>{@code role} 是战队内的角色（admin / leader / maintainer / member / guest），
 *       与 yudao 的系统角色不是一回事——系统角色管菜单，战队角色管业务落笔权限。</li>
 * </ul>
 */
@Schema(description = "管理后台 - Foray 按组菜单可见性 Response VO")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ForayGroupMenuRespDTO implements Serializable {

    @Schema(description = "用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long userId;

    @Schema(description = "战队角色，见 ForayRoleEnum", requiredMode = Schema.RequiredMode.REQUIRED, example = "member")
    private String role;

    @Schema(description = "可查看的组别代号数组", requiredMode = Schema.RequiredMode.REQUIRED, example = "[\"MECHANICAL\",\"ALGORITHM\"]")
    private List<String> viewableGroups;

    @Schema(description = "可见导航项，元素为 nav.ts 里的 href", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "[\"/overview\",\"/attendance\"]")
    private List<String> menus;

    @Schema(description = "导航项明细（含编号与中文名），前端可直接渲染", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<MenuItem> items;

    /**
     * 单个导航项。
     */
    @Schema(description = "导航项明细")
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MenuItem implements Serializable {

        @Schema(description = "路由地址，与 web/src/portal/nav.ts 的 href 一致", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "/attendance")
        private String href;

        @Schema(description = "三段式编号，与 nav.ts 的 no 一致", requiredMode = Schema.RequiredMode.REQUIRED, example = "02")
        private String no;

        @Schema(description = "中文名，与 nav.ts 的 name 一致", requiredMode = Schema.RequiredMode.REQUIRED, example = "考勤")
        private String name;

        @Schema(description = "英文名，与 nav.ts 的 en 一致", requiredMode = Schema.RequiredMode.REQUIRED, example = "attendance")
        private String en;

        @Schema(description = "所属导航分组标签", requiredMode = Schema.RequiredMode.REQUIRED, example = "MANAGEMENT")
        private String section;
    }

    /**
     * 把组别集合转成代号数组，顺序固定为 {@link ForayGroupEnum} 的声明顺序。
     */
    public static List<String> toCodes(List<ForayGroupEnum> groups) {
        return groups.stream().map(ForayGroupEnum::getCode).toList();
    }

}