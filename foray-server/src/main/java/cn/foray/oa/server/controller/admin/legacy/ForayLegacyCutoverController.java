package cn.foray.oa.server.controller.admin.legacy;

import cn.foray.oa.server.controller.admin.legacy.vo.ForayLegacyCutoverRespVO;
import cn.foray.oa.server.controller.admin.legacy.vo.ForayLegacyCutoverSaveReqVO;
import cn.foray.oa.server.controller.admin.legacy.vo.ForayLegacyReadonlyRespVO;
import cn.foray.oa.server.service.legacy.ForayLegacyCutoverService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 阶段 5 切流接口：旧门户只读探针 + 切流台账 + 反悔演练。
 *
 * <p>plan.md:143 阶段 5 的内容里写着「旧门户只读窗口 2 周做差异回查、切流」，
 * 这三个接口就是那句话的可执行部分；组织动作（谁先切、什么时候关旧门户）不在这里。
 *
 * <p>三处刻意收窄：
 * <ul>
 *   <li><b>探针只读</b>：旧门户每次开页面都会问，绝不能在探针里写表；</li>
 *   <li><b>没有批量切接口</b>：批量切流是组织动作，做成按钮后误点的代价是所有人同时失去旧门户；</li>
 *   <li><b>台账只追加</b>：改状态是插一行，不是覆盖——反悔时要能顺着历史往回找。</li>
 * </ul>
 */
@Tag(name = "管理后台 - Foray 切流")
@RestController
@RequestMapping("/foray/legacy")
public class ForayLegacyCutoverController {

    @Resource
    private ForayLegacyCutoverService cutoverService;

    @GetMapping("/readonly")
    @Operation(summary = "旧门户只读探针：该用户是否应只读")
    @Parameter(name = "userId", description = "新系统里的用户编号", required = true, example = "285")
    // 探针不设 @PreAuthorize：它是给旧门户的 FastAPI 进程调的，那边没有 yudao 的登录态。
    // 代价是这个端点可在内网被枚举（已知缺口，见手册第 6 节），但它只泄露「谁切了」，
    // 而切流名单本来就是要贴在会上给人看的。
    public CommonResult<ForayLegacyReadonlyRespVO> probe(
            @RequestParam(value = "userId", required = false) Long userId) {
        return success(cutoverService.probe(userId));
    }

    @GetMapping("/cutover")
    @Operation(summary = "切流台账列表（最新的在前）")
    @PreAuthorize("@ss.hasPermission('foray:migration:query')")
    public CommonResult<List<ForayLegacyCutoverRespVO>> list() {
        return success(cutoverService.list());
    }

    @PutMapping("/cutover")
    @Operation(summary = "修改某人是否已切（追加一行台账）")
    @PreAuthorize("@ss.hasPermission('foray:migration:write')")
    public CommonResult<ForayLegacyCutoverRespVO> change(@Valid @RequestBody ForayLegacyCutoverSaveReqVO reqVO) {
        return success(cutoverService.change(
                reqVO.getUserId(), reqVO.getCutover(), reqVO.getBatchNo(), reqVO.getNote()));
    }

    @PostMapping("/cutover/rehearse")
    @Operation(summary = "反悔演练：从最后切的一个人开始，逐个回退")
    @Parameter(name = "steps", description = "回退几步，默认 1", example = "3")
    @PreAuthorize("@ss.hasPermission('foray:migration:write')")
    public CommonResult<ForayLegacyCutoverRespVO.RehearseRespVO> rehearse(
            @Valid @RequestBody RehearseReqVO reqVO) {
        return success(cutoverService.rehearse(reqVO.getBatchNo(), reqVO.getSteps()));
    }

    /**
     * 反悔演练的请求体。
     *
     * <p>放在控制器内部而不是独立 VO 文件：只有一个可选的 batchNo 和一个可选的 steps，
     * 两者都允许缺省，单独开一个文件反而让人以为它有什么讲究。
     */
    @io.swagger.v3.oas.annotations.media.Schema(description = "反悔演练 - 请求")
    public static class RehearseReqVO {

        @io.swagger.v3.oas.annotations.media.Schema(description = "批次号；不传则退全表最后切的", example = "rel-1")
        private String batchNo;

        @io.swagger.v3.oas.annotations.media.Schema(description = "回退几步，默认 1", example = "3")
        private Integer steps;

        public String getBatchNo() {
            return batchNo;
        }

        public void setBatchNo(String batchNo) {
            this.batchNo = batchNo;
        }

        public Integer getSteps() {
            return steps;
        }

        public void setSteps(Integer steps) {
            this.steps = steps;
        }
    }
}