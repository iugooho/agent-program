package com.travelagent.travelplanner.common.security;

/**
 * 生成配置项密文的命令行工具。
 *
 * <p>用法：{@code APP_CONFIG_MASTER_KEY=<32位以上主密钥> java -cp app.jar
 * com.travelagent.travelplanner.common.security.ConfigEncryptCli <明文>}，
 * 输出可直接粘贴进 yml 的 {@code ENC(...)} 值。</p>
 */
public final class ConfigEncryptCli {

    private ConfigEncryptCli() {
    }

    /**
     * 命令行入口。
     *
     * @param args 待加密的明文，多个参数以空格拼接
     */
    public static void main(String[] args) {
        String masterKey = System.getenv("APP_CONFIG_MASTER_KEY");
        if (masterKey == null || masterKey.isBlank()) {
            System.err.println("请先设置环境变量 APP_CONFIG_MASTER_KEY（至少 32 个字符）再执行");
            return;
        }
        String plain = String.join(" ", args);
        if (plain.isBlank()) {
            System.err.println("用法: ConfigEncryptCli <明文配置值>");
            return;
        }
        String encrypted = ConfigCipher.encryptValue(masterKey, EncryptedPropertySource.LABEL, plain);
        System.out.println(encrypted);
    }
}
