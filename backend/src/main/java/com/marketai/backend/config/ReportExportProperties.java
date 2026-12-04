package com.marketai.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 报告导出配置 — 绑定 application.yml 中的 marketai.export 节点。
 *
 * <p>未显式配置时使用此处默认值, 环境变量映射见部署文档。</p>
 */
@Component
@ConfigurationProperties(prefix = "marketai.export")
public class ReportExportProperties {

    /** 导出文件存储目录。 */
    private String storageDir = "/tmp/marketai-exports";

    /** 导出文件保留天数。 */
    private int retentionDays = 7;

    /** PDF 导出字体路径。 */
    private String fontPath = "classpath:fonts/NotoSansSC-Regular.ttf";

    /** PDF 导出字体族名。 */
    private String fontFamily = "Noto Sans SC";

    public String getStorageDir() {
        return storageDir;
    }

    public void setStorageDir(String storageDir) {
        this.storageDir = storageDir;
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }

    public String getFontPath() {
        return fontPath;
    }

    public void setFontPath(String fontPath) {
        this.fontPath = fontPath;
    }

    public String getFontFamily() {
        return fontFamily;
    }

    public void setFontFamily(String fontFamily) {
        this.fontFamily = fontFamily;
    }
}
