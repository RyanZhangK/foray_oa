package cn.iocoder.yudao.module.foray.procurement.service.invoice;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo.ProcurementInvoicePageReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo.ProcurementInvoiceSaveVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementInvoiceDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementInvoiceMapper;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.service.application.ProcurementApplicationService;
import cn.iocoder.yudao.module.foray.procurement.service.application.ProcurementDataScopeResolver;
import cn.iocoder.yudao.module.foray.procurement.util.ProcurementDataScope;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.*;

/**
 * 采购发票 Service 实现类
 *
 * 安全要点：
 * 1. 文件只存 url，且 url 是 infra 文件服务的登记地址，不是可直接分享的公网直链；
 * 2. 读取/下载一律经本服务做「登录态 + 业务归属（申请人本人或审批/管理权限）」校验；
 * 3. 上传做 MIME 白名单与大小限制，避免把任意文件塞进发票表。
 *
 * @author foray
 */
@Service
@Slf4j
public class ProcurementInvoiceServiceImpl implements ProcurementInvoiceService {

    /**
     * 允许的发票文件类型
     */
    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "application/pdf", "image/jpeg", "image/jpg", "image/png");

    /**
     * 发票文件大小上限：10MB
     */
    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;

    /**
     * 读取发票时的安全上限：20MB（防止异常大文件打爆内存）
     */
    private static final long MAX_READ_BYTES = 20L * 1024 * 1024;

    /**
     * infra 文件目录
     */
    private static final String FILE_DIRECTORY = "foray/procurement/invoice";

    @Resource
    private ProcurementInvoiceMapper invoiceMapper;
    @Resource
    private ProcurementApplicationService applicationService;
    @Resource
    private ProcurementDataScopeResolver dataScopeResolver;
    @Resource
    private FileApi fileApi;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createInvoice(Long loginUserId, ProcurementInvoiceSaveVO saveVO, MultipartFile file) {
        // 1. 校验文件
        if (file == null || file.isEmpty()) {
            throw exception(INVOICE_UPLOAD_EMPTY);
        }
        String contentType = file.getContentType();
        if (contentType == null || !ALLOWED_CONTENT_TYPES.contains(contentType.toLowerCase())) {
            throw exception(INVOICE_UPLOAD_CONTENT_TYPE_INVALID, String.valueOf(contentType));
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw exception(INVOICE_UPLOAD_SIZE_EXCEED, MAX_FILE_SIZE / 1024 / 1024);
        }
        // 2. 校验业务归属：申请必须存在、属于当前用户本人（写操作不放宽到部门范围）、且仍可编辑
        ProcurementApplicationDO application = applicationService.getOwnedApplication(
                saveVO.getApplicationId(), loginUserId);
        if (!ProcurementBusinessStatusEnum.isEditable(application.getBusinessStatus())) {
            throw exception(INVOICE_DELETE_STATUS_INVALID, application.getApplicationNo());
        }
        // 3. 上传到 infra，只保存返回的 url
        String url;
        try {
            url = fileApi.createFile(file.getBytes(), file.getOriginalFilename(), FILE_DIRECTORY, contentType);
        } catch (IOException | RuntimeException ex) {
            log.error("[createInvoice][申请({}) 发票上传失败]", application.getApplicationNo(), ex);
            throw exception(INVOICE_UPLOAD_FAIL);
        }
        if (url == null || url.isBlank()) {
            throw exception(INVOICE_UPLOAD_FAIL);
        }
        // 4. 落库元数据
        ProcurementInvoiceDO invoice = BeanUtils.toBean(saveVO, ProcurementInvoiceDO.class);
        invoice.setFileName(file.getOriginalFilename());
        invoice.setFileUrl(url);
        invoice.setFileSize(file.getSize());
        invoice.setContentType(contentType);
        invoiceMapper.insert(invoice);
        return invoice.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateInvoice(Long loginUserId, ProcurementInvoiceSaveVO updateReqVO) {
        ProcurementInvoiceDO invoice = validateInvoiceExists(updateReqVO.getId());
        // 1. 归属校验：必须是申请人本人（或拥有 query 权限的管理员）
        validateWritable(invoice, loginUserId);
        // 2. 不允许把发票挂到其它申请上（applicationId 一旦创建即固定）
        if (updateReqVO.getApplicationId() != null
                && !Objects.equals(updateReqVO.getApplicationId(), invoice.getApplicationId())) {
            throw exception(INVOICE_NOT_BELONG_APPLICATION);
        }
        // 3. 只更新元数据：不接收文件、不接收 fileUrl
        ProcurementInvoiceDO updateObj = ProcurementInvoiceDO.builder()
                .id(invoice.getId())
                .invoiceType(updateReqVO.getInvoiceType())
                .invoiceNo(updateReqVO.getInvoiceNo())
                .invoiceDate(updateReqVO.getInvoiceDate())
                .amount(updateReqVO.getAmount())
                .remark(updateReqVO.getRemark())
                .build();
        invoiceMapper.updateById(updateObj);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteInvoice(Long loginUserId, Long id) {
        ProcurementInvoiceDO invoice = validateInvoiceExists(id);
        validateWritable(invoice, loginUserId);
        invoiceMapper.deleteById(id);
    }

    @Override
    public byte[] getInvoiceContent(Long loginUserId, Long id) {
        ProcurementInvoiceDO invoice = validateInvoiceExists(id);
        validateReadable(invoice, loginUserId);
        return readFile(invoice);
    }

    @Override
    public byte[] getInvoiceContentByApplication(Long loginUserId, Long applicationId, Long id) {
        ProcurementInvoiceDO invoice = validateInvoiceExists(id);
        // 双键校验：发票必须属于 URL 上声明的申请，否则按越权处理
        if (!Objects.equals(invoice.getApplicationId(), applicationId)) {
            throw exception(INVOICE_NOT_BELONG_APPLICATION);
        }
        validateReadable(invoice, loginUserId);
        return readFile(invoice);
    }

    @Override
    public ProcurementInvoiceDO getInvoice(Long id) {
        return validateInvoiceExists(id);
    }

    @Override
    public List<ProcurementInvoiceDO> getInvoiceListByApplicationId(Long applicationId) {
        return invoiceMapper.selectListByApplicationId(applicationId);
    }

    @Override
    public PageResult<ProcurementInvoiceDO> getInvoicePage(ProcurementInvoicePageReqVO reqVO, Long loginUserId) {
        ProcurementDataScope scope = dataScopeResolver.resolve(loginUserId);
        if (scope.isAll()) {
            return invoiceMapper.selectScopedPage(reqVO, null);
        }
        // 指定了申请：先按统一读范围校验可见，再限制到该申请的发票（防止通过 applicationId 枚举他人发票）
        if (reqVO.getApplicationId() != null) {
            applicationService.getApplicationForUser(reqVO.getApplicationId(), loginUserId);
            return invoiceMapper.selectScopedPage(reqVO, List.of(reqVO.getApplicationId()));
        }
        // 仅本人：必须指定自己有权的采购申请（保持原有契约）
        if (scope.isSelfOnly()) {
            throw exception(INVOICE_APPLICATION_ID_REQUIRED);
        }
        // 本部门范围：列出范围内申请下的发票
        List<Long> readableIds = applicationService.getReadableApplicationIds(loginUserId);
        if (readableIds == null || readableIds.isEmpty()) {
            return PageResult.empty();
        }
        return invoiceMapper.selectScopedPage(reqVO, readableIds);
    }

    // ========== 私有方法 ==========

    private ProcurementInvoiceDO validateInvoiceExists(Long id) {
        ProcurementInvoiceDO invoice = id != null ? invoiceMapper.selectById(id) : null;
        if (invoice == null) {
            throw exception(INVOICE_NOT_EXISTS);
        }
        return invoice;
    }

    /**
     * 变更权限（修改 / 删除）：申请人本人（或有 query 权限的管理员），且采购申请仍可编辑
     */
    private void validateWritable(ProcurementInvoiceDO invoice, Long loginUserId) {
        // 写操作只允许申请人本人：非本人直接报 1_020_000_028（APPLICATION_NOT_OWNER）
        ProcurementApplicationDO application = applicationService.getOwnedApplication(
                invoice.getApplicationId(), loginUserId);
        if (!ProcurementBusinessStatusEnum.isEditable(application.getBusinessStatus())) {
            throw exception(INVOICE_DELETE_STATUS_INVALID, application.getApplicationNo());
        }
    }

    /**
     * 下载权限（OA-07）：与申请列表/详情/统计共用同一读范围函数（ALL / DEPT / SELF）；
     * 不在范围内按原语义报 INVOICE_PERMISSION_DENY（403）。
     */
    private void validateReadable(ProcurementInvoiceDO invoice, Long loginUserId) {
        ProcurementApplicationDO application = applicationService.getApplication(invoice.getApplicationId());
        if (application == null) {
            throw exception(APPLICATION_NOT_EXISTS);
        }
        if (!applicationService.canReadApplication(application, loginUserId)) {
            throw exception(INVOICE_PERMISSION_DENY);
        }
    }

    private byte[] readFile(ProcurementInvoiceDO invoice) {
        CommonResult<byte[]> result = fileApi.getRegisteredFileContent(invoice.getFileUrl(), MAX_READ_BYTES);
        if (result == null || result.isError() || result.getData() == null) {
            log.error("[readFile][发票({}) 文件读取失败：{}]", invoice.getId(), result == null ? "null" : result.getMsg());
            throw exception(INVOICE_DOWNLOAD_FILE_GET_FAIL);
        }
        return result.getData();
    }

}