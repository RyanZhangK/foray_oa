package cn.iocoder.yudao.module.system.controller.admin.notice.vo;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * publishAt 反序列化三态：字段省略=保留原定时，显式 null=清空，非空=设置；请求不能注入内部 presence 标志。
 */
class NoticeSaveReqVOTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void omittedPublishAtKeepsExistingSchedule() throws Exception {
        NoticeSaveReqVO req = mapper.readValue("{\"title\":\"t\",\"type\":1,\"content\":\"c\",\"status\":0}", NoticeSaveReqVO.class);
        assertFalse(req.isPublishAtProvided());
        assertNull(req.getPublishAt());
    }

    @Test
    void explicitNullClearsExistingSchedule() throws Exception {
        NoticeSaveReqVO req = mapper.readValue("{\"publishAt\":null}", NoticeSaveReqVO.class);
        assertTrue(req.isPublishAtProvided());
        assertNull(req.getPublishAt());
    }

    @Test
    void explicitValueSetsSchedule() throws Exception {
        NoticeSaveReqVO req = mapper.readValue("{\"publishAt\":\"2026-12-21T09:30:00\"}", NoticeSaveReqVO.class);
        assertTrue(req.isPublishAtProvided());
        assertEquals(LocalDateTime.of(2026, 12, 21, 9, 30), req.getPublishAt());
    }

    @Test
    void requestCannotInjectPresenceFlagAndResponseOmitsIt() throws Exception {
        NoticeSaveReqVO req = mapper.readValue("{\"publishAtProvided\":true,\"title\":\"t\"}", NoticeSaveReqVO.class);
        assertFalse(req.isPublishAtProvided(), "内部标志不可由请求体注入");
        assertFalse(mapper.writeValueAsString(req).contains("publishAtProvided"));
    }
}
