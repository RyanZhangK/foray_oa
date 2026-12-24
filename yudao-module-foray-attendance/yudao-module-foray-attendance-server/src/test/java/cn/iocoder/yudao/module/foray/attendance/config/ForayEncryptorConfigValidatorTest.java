package cn.iocoder.yudao.module.foray.attendance.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hutool.crypto.SecureUtil;
import cn.hutool.crypto.symmetric.AES;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

/**
 * 启动期加密密钥校验：与 Hutool AES 的 16/24/32 字节密钥约束一致，且不把示例值当默认值。
 */
class ForayEncryptorConfigValidatorTest {

    @Test
    @DisplayName("空值、空白及示例占位值启动失败，错误信息包含配置项但不回显密钥")
    void emptyOrPlaceholderFails() {
        for (String password : new String[]{null, "", "   ", "change-me-encryptor", "change_me_aes"}) {
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> ForayEncryptorConfigValidator.validateEncryptorPassword(password));
            assertTrue(ex.getMessage().contains("FORAY_ENCRYPTOR_PASSWORD"), ex.getMessage());
            assertTrue(ex.getMessage().contains("mybatis-plus.encryptor.password"), ex.getMessage());
            if (password != null && !password.isBlank()) {
                assertTrue(!ex.getMessage().contains(password), ex.getMessage());
            }
        }
    }

    @Test
    @DisplayName("AES 仅接受 16/24/32 字节：合法长度通过，其他长度失败并只报告长度")
    void aesKeyByteLengths() {
        for (String password : new String[]{"0123456789abcdef", "0123456789abcdefghijklmn",
                "0123456789abcdefghijklmnopqrstuv"}) {
            assertDoesNotThrow(() -> ForayEncryptorConfigValidator.validateEncryptorPassword(password));
        }
        for (String password : new String[]{"short", "0123456789abcde", "0123456789abcdefg",
                "0123456789abcdefghijklmnopqrstu"}) {
            int length = password.getBytes(StandardCharsets.UTF_8).length;
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> ForayEncryptorConfigValidator.validateEncryptorPassword(password));
            assertTrue(ex.getMessage().contains("当前为 " + length + " 字节"), ex.getMessage());
            assertTrue(!ex.getMessage().contains(password), ex.getMessage());
        }
    }

    @Test
    @DisplayName("openssl rand -hex 16 的 32 个 ASCII 字符可直接用于 EncryptTypeHandler 同款 Hutool AES")
    void randomHexKeyWorksWithEncryptTypeHandlerAlgorithm() {
        String password = "0123456789abcdef0123456789abcdef";
        assertDoesNotThrow(() -> ForayEncryptorConfigValidator.validateEncryptorPassword(password));
        AES aes = SecureUtil.aes(password.getBytes(StandardCharsets.UTF_8));
        String cipher = aes.encryptHex("foray");
        assertEquals("foray", aes.decryptStr(cipher));
    }

    @Test
    @DisplayName("按 UTF-8 字节而非字符数校验（含多字节字符的 24 字节密钥通过）")
    void utf8ByteLength() {
        assertDoesNotThrow(() -> ForayEncryptorConfigValidator.validateEncryptorPassword("密钥密钥密钥密钥"));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> ForayEncryptorConfigValidator.validateEncryptorPassword("密钥"));
        assertTrue(ex.getMessage().contains("当前为 6 字节"), ex.getMessage());
    }

}
