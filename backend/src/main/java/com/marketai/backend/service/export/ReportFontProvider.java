package com.marketai.backend.service.export;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.config.ReportExportProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.awt.Font;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * 导出字体提供器：PDF 与图表共用同一份 TTF。
 *
 * <p>字体路径支持 {@code classpath:} 前缀与文件系统路径；classpath 资源会被复制到
 * 临时文件，以满足 OpenHTMLToPDF 对真实 {@link File} 的要求。字体缺失时抛出
 * {@link ResultCode#EXPORT_GENERATION_FAILED}，避免生成豆腐块 PDF。</p>
 */
@Slf4j
@Component
public class ReportFontProvider {

    private static final String CLASSPATH_PREFIX = "classpath:";

    private final ReportExportProperties properties;

    private volatile File cachedFile;

    private volatile Font cachedFont;

    public ReportFontProvider(ReportExportProperties properties) {
        this.properties = properties;
    }

    /**
     * 返回可供 OpenHTMLToPDF / PDFBox 使用的字体文件。
     */
    public File fontFile() {
        File file = cachedFile;
        if (file == null) {
            synchronized (this) {
                file = cachedFile;
                if (file == null) {
                    file = loadFile(properties.getFontPath());
                    cachedFile = file;
                }
            }
        }
        return file;
    }

    /**
     * 创建指定字号的 AWT 字体副本，供 JFreeChart 绘制中文。
     */
    public Font awtFont(float size) {
        Font base = cachedFont;
        if (base == null) {
            synchronized (this) {
                base = cachedFont;
                if (base == null) {
                    base = loadFont(fontFile());
                    cachedFont = base;
                }
            }
        }
        return base.deriveFont(size);
    }

    /**
     * CSS / PDF 中使用的字体族名，优先取配置值。
     */
    public String familyName() {
        String configured = properties.getFontFamily();
        if (configured != null && !configured.isBlank()) {
            return configured.trim();
        }
        return awtFont(12f).getFamily();
    }

    private File loadFile(String path) {
        if (path == null || path.isBlank()) {
            throw missing(path);
        }
        String normalized = path.trim();
        if (normalized.startsWith(CLASSPATH_PREFIX)) {
            String location = normalized.substring(CLASSPATH_PREFIX.length());
            ClassPathResource resource = new ClassPathResource(location);
            if (!resource.exists()) {
                throw missing(normalized);
            }
            try (InputStream in = resource.getInputStream()) {
                File temp = Files.createTempFile("marketai-report-font-", ".ttf").toFile();
                temp.deleteOnExit();
                Files.copy(in, temp.toPath(), StandardCopyOption.REPLACE_EXISTING);
                return temp;
            } catch (IOException e) {
                log.error("[ReportFontProvider] 读取 classpath 字体失败: {}", normalized, e);
                throw new BusinessException(ResultCode.EXPORT_GENERATION_FAILED.getCode(),
                        "导出字体读取失败: " + normalized);
            }
        }
        File file = new File(normalized);
        if (!file.isFile()) {
            throw missing(normalized);
        }
        return file;
    }

    private Font loadFont(File file) {
        try {
            return Font.createFont(Font.TRUETYPE_FONT, file);
        } catch (IOException | java.awt.FontFormatException e) {
            log.error("[ReportFontProvider] 字体文件无法解析: {}", file.getAbsolutePath(), e);
            throw new BusinessException(ResultCode.EXPORT_GENERATION_FAILED.getCode(),
                    "导出字体加载失败: " + file.getAbsolutePath());
        }
    }

    private BusinessException missing(String path) {
        return new BusinessException(ResultCode.EXPORT_GENERATION_FAILED.getCode(),
                "导出字体缺失: " + path);
    }
}
