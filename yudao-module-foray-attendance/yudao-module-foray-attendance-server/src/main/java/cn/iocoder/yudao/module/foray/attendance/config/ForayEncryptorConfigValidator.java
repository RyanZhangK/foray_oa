package cn.iocoder.yudao.module.foray.attendance.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * MyBatis 加密字段密钥的启动校验。
 *
 * <p>{@code EncryptTypeHandler}（Hutool 5.8.48）用 {@code SecureUtil.aes(password.getBytes())}
 * 构建 AES（JDK 默认 AES/ECB/PKCS5Padding）。AES 只接受 16/24/32 字节密钥；空值原本要到首次
 * 读写加密字段才失败，示例占位值也可能带着错误长度进入部署。这里在启动阶段按同一算法要求
 * 校验，错误信息只报告属性名与合法长度，不输出密钥。
 */
@Component
public class ForayEncryptorConfigValidator implements InitializingBean {

    /** 与 application.yaml 中 mybatis-plus.encryptor.password 的占位名一致。 */
    static final String PROPERTY_NAME = "mybatis-plus.encryptor.password";

    @Value("${mybatis-plus.encryptor.password:}")
    private String encryptorPassword;

    @Override
    public void afterPropertiesSet() {
        validateEncryptorPassword(encryptorPassword);
    }

    /**
     * 校验加密密钥：非空、非示例占位，且 UTF-8 字节长度是 AES 支持的 16/24/32。
     */
    public static void validateEncryptorPassword(String password) {
        String value = password == null ? "" : password;
        String trimmed = value.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("change-me") || trimmed.startsWith("change_me")) {
            throw new IllegalStateException("必须通过 FORAY_ENCRYPTOR_PASSWORD（" + PROPERTY_NAME + "）"
                    + "配置非空且非示例占位的加密密钥；示例模板中的值不能直接启动。");
        }
        int length = value.getBytes(StandardCharsets.UTF_8).length;
        if (length != 16 && length != 24 && length != 32) {
            throw new IllegalStateException("FORAY_ENCRYPTOR_PASSWORD（" + PROPERTY_NAME + "）的 UTF-8 字节长度必须为 "
                    + "16、24 或 32（AES-128/192/256），当前为 " + length + " 字节。");
        }
    }

}
