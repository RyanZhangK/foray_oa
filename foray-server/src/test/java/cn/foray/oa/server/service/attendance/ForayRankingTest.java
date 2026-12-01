package cn.foray.oa.server.service.attendance;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceRankRespVO;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 排行榜名次规则的冻结测试。
 *
 * <p>名次是前端「排行榜」页直接展示给用户的数字，而 {@code rule} 字段还把它写成了文案承诺：
 * 「同分并列同名次（竞争排名）」。这类规则不会在编译期或运行期报错，只会安静地错——
 * 比如有人把竞争排名改成密集排名，页面上就会出现「第 3 个人、第 3 名、第 4 名」这种自相矛盾的榜单。
 *
 * <p>这里钉死三个场景：无并列、中段并列、并列后跳号，以及「单条」的边界。
 */
class ForayRankingTest {

    private final ForayAttendanceReportServiceImpl service = new ForayAttendanceReportServiceImpl();

    @Test
    @DisplayName("竞争排名：1,2,2,4（并列后跳号）")
    void assignRanks_competitiveRanking() {
        List<ForayAttendanceRankRespVO.Item> items = List.of(
                item("166.5"), item("160.0"), item("160.0"), item("150.25"));

        service.assignRanks(new ArrayList<>(items));

        assertEquals(List.of(1, 2, 2, 4), ranksOf(items));
    }

    @Test
    @DisplayName("全员同分：所有人并列第 1")
    void assignRanks_allTied() {
        List<ForayAttendanceRankRespVO.Item> items = List.of(
                item("42.00"), item("42.0"), item("42"));

        service.assignRanks(new ArrayList<>(items));

        // 注意 42.00 / 42.0 / 42 在数值上相等：这里同时验证了比较用的是 compareTo 而不是 equals。
        assertEquals(List.of(1, 1, 1), ranksOf(items));
    }

    @Test
    @DisplayName("无并列：名次即序号")
    void assignRanks_noTie() {
        List<ForayAttendanceRankRespVO.Item> items = List.of(
                item("9.5"), item("8.5"), item("7.5"));

        service.assignRanks(new ArrayList<>(items));

        assertEquals(List.of(1, 2, 3), ranksOf(items));
    }

    @Test
    @DisplayName("空榜与单人边界：不抛异常")
    void assignRanks_emptyAndSingle() {
        service.assignRanks(new ArrayList<>());

        List<ForayAttendanceRankRespVO.Item> single = List.of(item("1.00"));
        service.assignRanks(new ArrayList<>(single));
        assertEquals(List.of(1), ranksOf(single));
    }

    private static ForayAttendanceRankRespVO.Item item(String hours) {
        ForayAttendanceRankRespVO.Item item = new ForayAttendanceRankRespVO.Item();
        item.setTotalHours(new BigDecimal(hours));
        return item;
    }

    private static List<Integer> ranksOf(List<ForayAttendanceRankRespVO.Item> items) {
        return items.stream().map(ForayAttendanceRankRespVO.Item::getRank).toList();
    }

}