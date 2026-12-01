package cn.iocoder.yudao.module.foray.procurement.service.code;

import cn.iocoder.yudao.module.foray.procurement.dal.mysql.code.ProcurementCodeSeqMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * {@link ProcurementCodeServiceImpl} 单元测试：编号并发唯一。
 *
 * 编号唯一的最终保证在数据库（foray_procurement_code_seq 的唯一键 + MySQL 原子自增，
 * 以及 foray_procurement_application.uk_application_no），这里验证：
 * <ul>
 *     <li>取号 SQL 的入参（赛季去后缀、分类缩写在服务端计算，客户端无法影响）；</li>
 *     <li>并发取号不会得到重复编号（同一原子的序列下发不同序号）；</li>
 *     <li>取号失败时报错而不是返回重复编号。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class ProcurementCodeServiceImplTest {

    @Mock
    private ProcurementCodeSeqMapper codeSeqMapper;

    @InjectMocks
    private ProcurementCodeServiceImpl codeService;

    private final AtomicInteger sequence = new AtomicInteger();

    @BeforeEach
    void setUp() {
        sequence.set(0);
    }

    /**
     * 模拟 MySQL 的 LAST_INSERT_ID(current_seq + 1)：每次调用返回唯一的新序号
     */
    private void stubSequence() {
        when(codeSeqMapper.incrementAndGet(anyString(), anyString(), anyLong(), anyString(), any(LocalDateTime.class)))
                .thenAnswer(invocation -> (long) sequence.incrementAndGet());
    }

    @AfterEach
    void tearDown() {
        sequence.set(0);
    }

    @Test
    void generate_application_no_normalizes_season_and_category() {
        stubSequence();
        String applicationNo = codeService.generateApplicationNo("2027赛季", "标准件");

        assertEquals("2027-BZJ-0001", applicationNo);
        // 客户端传入的「2027赛季」不会原样落库，分类缩写由服务端按枚举映射
        org.mockito.Mockito.verify(codeSeqMapper).incrementAndGet(eq("2027"), eq("BZJ"), anyLong(), anyString(),
                any(LocalDateTime.class));
    }

    @Test
    void unknown_category_falls_back_to_qt() {
        stubSequence();
        assertEquals("2028-QT-0001", codeService.generateApplicationNo("2028", "不存在的分类"));
    }

    @Test
    void concurrent_generate_yields_unique_numbers() throws Exception {
        stubSequence();
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<String>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> codeService.generateApplicationNo("2027", "加工件"));
            }
            List<Future<String>> futures = pool.invokeAll(tasks);
            Set<String> numbers = new HashSet<>();
            for (Future<String> future : futures) {
                numbers.add(future.get());
            }
            // 16 次并发取号 → 16 个互不相同的编号
            assertEquals(threads, numbers.size());
            for (String number : numbers) {
                org.junit.jupiter.api.Assertions.assertTrue(number.matches("^2027-JGJ-\\d{4,6}$"), number);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void generate_fails_loudly_when_sequence_not_returned() {
        when(codeSeqMapper.incrementAndGet(anyString(), anyString(), anyLong(), anyString(), any(LocalDateTime.class)))
                .thenReturn(0L);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> codeService.generateApplicationNo("2027", "电机"));
        // 宁可失败，也绝不返回一个可能重复的编号
        org.junit.jupiter.api.Assertions.assertTrue(ex.getMessage().contains("取号失败"));
    }

    @Test
    void blank_season_is_rejected() {
        assertThrows(IllegalArgumentException.class, () -> codeService.generateApplicationNo("  ", "电机"));
    }

}