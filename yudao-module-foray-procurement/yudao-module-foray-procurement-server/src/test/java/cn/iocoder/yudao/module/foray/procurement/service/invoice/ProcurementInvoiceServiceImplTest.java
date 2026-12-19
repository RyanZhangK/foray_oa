package cn.iocoder.yudao.module.foray.procurement.service.invoice;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo.ProcurementInvoicePageReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo.ProcurementInvoiceSaveVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementInvoiceDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementInvoiceMapper;
import cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.service.application.ProcurementApplicationService;
import cn.iocoder.yudao.module.foray.procurement.service.application.ProcurementDataScopeResolver;
import cn.iocoder.yudao.module.foray.procurement.util.ProcurementDataScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ProcurementInvoiceServiceImpl} 单元测试：发票越权。
 *
 * 关键约束：文件只存 infra 返回的 URL；meta 里的 fileUrl 永远由服务端写入；
 * 下载必须同时校验「业务归属」（发票属于该申请、申请属于当前用户），绝不允许匿名直链。
 */
@ExtendWith(MockitoExtension.class)
class ProcurementInvoiceServiceImplTest {

    private static final Long LOGIN_USER_ID = 100L;
    private static final Long OTHER_USER_ID = 200L;
    private static final String FILE_URL = "foray/procurement/invoice/invoice-1.pdf";
    private static final byte[] PDF_BYTES = "%PDF-1.4 mock".getBytes(StandardCharsets.UTF_8);

    @Mock
    private ProcurementInvoiceMapper invoiceMapper;
    @Mock
    private ProcurementApplicationService applicationService;
    @Mock
    private FileApi fileApi;
    @Mock
    private ProcurementDataScopeResolver dataScopeResolver;

    @InjectMocks
    private ProcurementInvoiceServiceImpl invoiceService;

    private ProcurementApplicationDO application;

    @BeforeEach
    void setUp() {
        application = ProcurementApplicationDO.builder()
                .id(1000L)
                .applicationNo("2027-BZJ-0001")
                .startUserId(LOGIN_USER_ID)
                .businessStatus(ProcurementBusinessStatusEnum.DRAFT.getStatus())
                .build();
    }

    @Test
    void upload_stores_infra_url_and_server_metadata() {
        when(applicationService.getOwnedApplication(1000L, LOGIN_USER_ID)).thenReturn(application);
        when(fileApi.createFile(any(byte[].class), anyString(), anyString(), anyString())).thenReturn(FILE_URL);
        ProcurementInvoiceSaveVO saveVO = newSaveVO();

        invoiceService.createInvoice(LOGIN_USER_ID, saveVO, pdfFile());

        ArgumentCaptor<ProcurementInvoiceDO> captor = ArgumentCaptor.forClass(ProcurementInvoiceDO.class);
        verify(invoiceMapper).insert(captor.capture());
        ProcurementInvoiceDO inserted = captor.getValue();
        // URL / 文件名 / 大小 / MIME 全部来自服务端与 FileApi，不来自前端
        assertEquals(FILE_URL, inserted.getFileUrl());
        assertEquals("发票.pdf", inserted.getFileName());
        assertEquals(PDF_BYTES.length, inserted.getFileSize());
        assertEquals("application/pdf", inserted.getContentType());
        assertEquals(1000L, inserted.getApplicationId());
        verify(fileApi).createFile(eq(PDF_BYTES), eq("发票.pdf"), eq("foray/procurement/invoice"), eq("application/pdf"));
    }

    @Test
    void upload_rejects_other_users_application() {
        when(applicationService.getOwnedApplication(1000L, LOGIN_USER_ID))
                .thenThrow(new ServiceException(ErrorCodeConstants.APPLICATION_NOT_OWNER));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> invoiceService.createInvoice(LOGIN_USER_ID, newSaveVO(), pdfFile()));

        assertEquals(ErrorCodeConstants.APPLICATION_NOT_OWNER.getCode(), ex.getCode());
        verify(fileApi, never()).createFile(any(), anyString(), anyString(), anyString());
        verify(invoiceMapper, never()).insert(any(ProcurementInvoiceDO.class));
    }

    @Test
    void upload_rejects_after_submitted() {
        application.setBusinessStatus(ProcurementBusinessStatusEnum.APPROVING.getStatus());
        when(applicationService.getOwnedApplication(1000L, LOGIN_USER_ID)).thenReturn(application);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> invoiceService.createInvoice(LOGIN_USER_ID, newSaveVO(), pdfFile()));

        assertEquals(ErrorCodeConstants.INVOICE_DELETE_STATUS_INVALID.getCode(), ex.getCode());
        verify(fileApi, never()).createFile(any(), anyString(), anyString(), anyString());
    }

    @Test
    void upload_rejects_invalid_content_type() {
        MockMultipartFile exe = new MockMultipartFile("file", "evil.exe",
                "application/x-msdownload", PDF_BYTES);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> invoiceService.createInvoice(LOGIN_USER_ID, newSaveVO(), exe));

        assertEquals(ErrorCodeConstants.INVOICE_UPLOAD_CONTENT_TYPE_INVALID.getCode(), ex.getCode());
        verify(invoiceMapper, never()).insert(any(ProcurementInvoiceDO.class));
    }

    @Test
    void upload_rejects_oversized_file() {
        byte[] big = new byte[10 * 1024 * 1024 + 1];
        MockMultipartFile file = new MockMultipartFile("file", "big.pdf", "application/pdf", big);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> invoiceService.createInvoice(LOGIN_USER_ID, newSaveVO(), file));

        assertEquals(ErrorCodeConstants.INVOICE_UPLOAD_SIZE_EXCEED.getCode(), ex.getCode());
    }

    @Test
    void download_returns_bytes_for_owner() {
        when(invoiceMapper.selectById(500L)).thenReturn(invoice(1000L));
        when(applicationService.getApplication(1000L)).thenReturn(application);
        when(applicationService.canReadApplication(application, LOGIN_USER_ID)).thenReturn(true);
        when(fileApi.getRegisteredFileContent(FILE_URL, 20L * 1024 * 1024))
                .thenReturn(CommonResult.success(PDF_BYTES));

        assertArrayEquals(PDF_BYTES, invoiceService.getInvoiceContent(LOGIN_USER_ID, 500L));
    }

    @Test
    void download_denies_other_users() {
        when(invoiceMapper.selectById(500L)).thenReturn(invoice(1000L));
        when(applicationService.getApplication(1000L)).thenReturn(application);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> invoiceService.getInvoiceContent(OTHER_USER_ID, 500L));

        assertEquals(ErrorCodeConstants.INVOICE_PERMISSION_DENY.getCode(), ex.getCode());
        verify(fileApi, never()).getRegisteredFileContent(anyString(), anyLong());
    }

    @Test
    void download_denies_anonymous() {
        when(invoiceMapper.selectById(500L)).thenReturn(invoice(1000L));
        when(applicationService.getApplication(1000L)).thenReturn(application);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> invoiceService.getInvoiceContent(null, 500L));

        assertEquals(ErrorCodeConstants.INVOICE_PERMISSION_DENY.getCode(), ex.getCode());
    }

    @Test
    void download_rejects_invoice_from_another_application() {
        // 发票 500 属于申请 1000，却在申请 999 的下载地址里请求 → 越权
        when(invoiceMapper.selectById(500L)).thenReturn(invoice(1000L));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> invoiceService.getInvoiceContentByApplication(LOGIN_USER_ID, 999L, 500L));

        assertEquals(ErrorCodeConstants.INVOICE_NOT_BELONG_APPLICATION.getCode(), ex.getCode());
        verify(fileApi, never()).getRegisteredFileContent(anyString(), anyLong());
    }

    @Test
    void download_fails_closed_when_file_missing() {
        when(invoiceMapper.selectById(500L)).thenReturn(invoice(1000L));
        when(applicationService.getApplication(1000L)).thenReturn(application);
        when(applicationService.canReadApplication(application, LOGIN_USER_ID)).thenReturn(true);
        when(fileApi.getRegisteredFileContent(FILE_URL, 20L * 1024 * 1024))
                .thenReturn(CommonResult.error(1, "文件不存在"));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> invoiceService.getInvoiceContent(LOGIN_USER_ID, 500L));

        assertEquals(ErrorCodeConstants.INVOICE_DOWNLOAD_FILE_GET_FAIL.getCode(), ex.getCode());
    }

    @Test
    void delete_requires_editable_application_and_owner() {
        when(invoiceMapper.selectById(500L)).thenReturn(invoice(1000L));
        when(applicationService.getOwnedApplication(1000L, LOGIN_USER_ID))
                .thenThrow(new ServiceException(ErrorCodeConstants.APPLICATION_NOT_OWNER));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> invoiceService.deleteInvoice(LOGIN_USER_ID, 500L));

        assertEquals(ErrorCodeConstants.APPLICATION_NOT_OWNER.getCode(), ex.getCode());
        verify(invoiceMapper, never()).deleteById(anyLong());
    }

    @Test
    void page_for_normal_user_requires_own_application_and_never_lists_others() {
        ProcurementInvoicePageReqVO reqVO = new ProcurementInvoicePageReqVO();
        when(dataScopeResolver.resolve(LOGIN_USER_ID)).thenReturn(ProcurementDataScope.self(LOGIN_USER_ID));
        // 1. 不带 applicationId：普通用户不许查全量
        ServiceException ex = assertThrows(ServiceException.class,
                () -> invoiceService.getInvoicePage(reqVO, LOGIN_USER_ID));
        assertEquals(ErrorCodeConstants.INVOICE_APPLICATION_ID_REQUIRED.getCode(), ex.getCode());

        // 2. 带上 applicationId：必须校验归属，且只查该申请
        reqVO.setApplicationId(1000L);
        when(applicationService.getApplicationForUser(1000L, LOGIN_USER_ID)).thenReturn(application);
        when(invoiceMapper.selectScopedPage(eq(reqVO), eq(java.util.List.of(1000L))))
                .thenReturn(cn.iocoder.yudao.framework.common.pojo.PageResult.empty());
        assertTrue(invoiceService.getInvoicePage(reqVO, LOGIN_USER_ID).getList().isEmpty());

        // 3. 越权申请直接抛错，不落查询
        when(applicationService.getApplicationForUser(2000L, LOGIN_USER_ID))
                .thenThrow(new ServiceException(ErrorCodeConstants.APPLICATION_NOT_OWNER));
        reqVO.setApplicationId(2000L);
        ServiceException denied = assertThrows(ServiceException.class,
                () -> invoiceService.getInvoicePage(reqVO, LOGIN_USER_ID));
        assertEquals(ErrorCodeConstants.APPLICATION_NOT_OWNER.getCode(), denied.getCode());
        verify(invoiceMapper, never()).selectScopedPage(eq(reqVO), eq(java.util.List.of(2000L)));
    }

    @Test
    void page_for_department_scope_lists_only_readable_applications() {
        ProcurementInvoicePageReqVO reqVO = new ProcurementInvoicePageReqVO();
        ProcurementDataScope dept = ProcurementDataScope.dept(LOGIN_USER_ID, java.util.Set.of(30L));
        when(dataScopeResolver.resolve(LOGIN_USER_ID)).thenReturn(dept);
        when(applicationService.getReadableApplicationIds(LOGIN_USER_ID)).thenReturn(java.util.List.of(1000L, 1001L));
        when(invoiceMapper.selectScopedPage(eq(reqVO), eq(java.util.List.of(1000L, 1001L))))
                .thenReturn(cn.iocoder.yudao.framework.common.pojo.PageResult.empty());

        assertTrue(invoiceService.getInvoicePage(reqVO, LOGIN_USER_ID).getList().isEmpty());
        verify(invoiceMapper).selectScopedPage(reqVO, java.util.List.of(1000L, 1001L));
    }

    @Test
    void page_for_all_scope_ignores_application_narrowing_and_queries_all() {
        ProcurementInvoicePageReqVO reqVO = new ProcurementInvoicePageReqVO();
        when(dataScopeResolver.resolve(LOGIN_USER_ID)).thenReturn(ProcurementDataScope.all(LOGIN_USER_ID));
        when(invoiceMapper.selectScopedPage(eq(reqVO), eq(null)))
                .thenReturn(cn.iocoder.yudao.framework.common.pojo.PageResult.empty());

        assertTrue(invoiceService.getInvoicePage(reqVO, LOGIN_USER_ID).getList().isEmpty());
        verify(invoiceMapper).selectScopedPage(reqVO, null);
    }

    @Test
    void download_is_allowed_for_department_scope_member() {
        when(invoiceMapper.selectById(500L)).thenReturn(invoice(1000L));
        when(applicationService.getApplication(1000L)).thenReturn(application);
        when(applicationService.canReadApplication(application, LOGIN_USER_ID)).thenReturn(true);
        when(fileApi.getRegisteredFileContent(FILE_URL, 20L * 1024 * 1024))
                .thenReturn(CommonResult.success(PDF_BYTES));

        // 读范围统一由 canReadApplication 判定（all / dept / self 同一函数）
        assertArrayEquals(PDF_BYTES, invoiceService.getInvoiceContent(LOGIN_USER_ID, 500L));
        verify(applicationService).canReadApplication(application, LOGIN_USER_ID);
    }

    @Test
    void update_requires_owner_and_never_moves_invoice_to_another_application() {
        when(invoiceMapper.selectById(500L)).thenReturn(invoice(1000L));
        // 非本人：直接拒绝，不落库
        when(applicationService.getOwnedApplication(1000L, OTHER_USER_ID))
                .thenThrow(new ServiceException(ErrorCodeConstants.APPLICATION_NOT_OWNER));
        ProcurementInvoiceSaveVO updateReqVO = newSaveVO();
        updateReqVO.setId(500L);
        ServiceException ex = assertThrows(ServiceException.class,
                () -> invoiceService.updateInvoice(OTHER_USER_ID, updateReqVO));
        assertEquals(ErrorCodeConstants.APPLICATION_NOT_OWNER.getCode(), ex.getCode());
        verify(invoiceMapper, never()).updateById(any(ProcurementInvoiceDO.class));

        // 本人但想把发票挂到别人的申请上：拒绝
        when(applicationService.getOwnedApplication(1000L, LOGIN_USER_ID)).thenReturn(application);
        updateReqVO.setApplicationId(2000L);
        ServiceException moved = assertThrows(ServiceException.class,
                () -> invoiceService.updateInvoice(LOGIN_USER_ID, updateReqVO));
        assertEquals(ErrorCodeConstants.INVOICE_NOT_BELONG_APPLICATION.getCode(), moved.getCode());
    }

    @Test
    void update_never_accepts_file_url_or_file_metadata_from_client() {
        when(invoiceMapper.selectById(500L)).thenReturn(invoice(1000L));
        when(applicationService.getOwnedApplication(1000L, LOGIN_USER_ID)).thenReturn(application);
        ProcurementInvoiceSaveVO updateReqVO = newSaveVO();
        updateReqVO.setId(500L);
        updateReqVO.setInvoiceNo("3300999999");

        invoiceService.updateInvoice(LOGIN_USER_ID, updateReqVO);

        ArgumentCaptor<ProcurementInvoiceDO> captor = ArgumentCaptor.forClass(ProcurementInvoiceDO.class);
        verify(invoiceMapper).updateById(captor.capture());
        ProcurementInvoiceDO updateObj = captor.getValue();
        assertEquals(500L, updateObj.getId());
        assertEquals("3300999999", updateObj.getInvoiceNo());
        // fileUrl / fileName / fileSize / contentType 只能来自服务端，修改接口一律不写
        org.junit.jupiter.api.Assertions.assertNull(updateObj.getFileUrl());
        org.junit.jupiter.api.Assertions.assertNull(updateObj.getFileName());
        org.junit.jupiter.api.Assertions.assertNull(updateObj.getFileSize());
        org.junit.jupiter.api.Assertions.assertNull(updateObj.getContentType());
    }

    @Test
    void download_file_name_is_sanitized_against_header_injection() {
        String cleaned = cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice
                .ProcurementInvoiceController.sanitizeFileName("发票\r\nx-injected: 1\"evil.pdf");
        org.junit.jupiter.api.Assertions.assertFalse(cleaned.contains("\r"));
        org.junit.jupiter.api.Assertions.assertFalse(cleaned.contains("\n"));
        org.junit.jupiter.api.Assertions.assertFalse(cleaned.contains("\""));
        org.junit.jupiter.api.Assertions.assertTrue(cleaned.endsWith(".pdf"));
        assertEquals("invoice",
                cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice
                        .ProcurementInvoiceController.sanitizeFileName(null));
    }

    @Test
    void invoice_resp_never_exposes_file_url_directly() {
        // 响应 VO 不含 fileUrl：前端只能用 /download 接口（带权限校验）取文件
        assertFalse(java.util.Arrays.stream(
                        cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo.ProcurementInvoiceRespVO.class
                                .getDeclaredFields())
                .anyMatch(field -> field.getName().equals("fileUrl")));
    }

    // ========== 辅助 ==========

    private static MockMultipartFile pdfFile() {
        return new MockMultipartFile("file", "发票.pdf", "application/pdf", PDF_BYTES);
    }

    private static ProcurementInvoiceSaveVO newSaveVO() {
        ProcurementInvoiceSaveVO saveVO = new ProcurementInvoiceSaveVO();
        saveVO.setApplicationId(1000L);
        saveVO.setInvoiceType(1);
        saveVO.setInvoiceNo("3300123456");
        saveVO.setInvoiceDate(LocalDate.of(2027, 1, 5));
        saveVO.setAmount(new BigDecimal("1234.56"));
        saveVO.setRemark("测试发票");
        return saveVO;
    }

    private ProcurementInvoiceDO invoice(Long applicationId) {
        return ProcurementInvoiceDO.builder()
                .id(500L)
                .applicationId(applicationId)
                .fileName("发票.pdf")
                .fileUrl(FILE_URL)
                .fileSize((long) PDF_BYTES.length)
                .contentType("application/pdf")
                .build();
    }

}