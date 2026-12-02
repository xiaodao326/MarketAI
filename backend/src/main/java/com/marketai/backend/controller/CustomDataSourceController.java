package com.marketai.backend.controller;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.entity.User;
import com.marketai.backend.service.CustomDataSourceService;
import com.marketai.backend.vo.datasource.CustomParseResultVO;
import com.marketai.backend.vo.datasource.CustomUploadResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 自定义数据上传接口：文件解析预览与按列映射导入。
 *
 * <p>仅做登录态校验，项目归属与数据校验由 {@link CustomDataSourceService} 完成。</p>
 */
@RestController
@RequestMapping("/api/v2/datasources/custom")
@RequiredArgsConstructor
@Tag(name = "自定义数据上传", description = "解析 CSV/Excel/JSON 并按列映射导入趋势数据")
public class CustomDataSourceController {

    private final CustomDataSourceService customDataSourceService;

    @PostMapping(value = "/parse", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "解析上传文件", description = "返回列名、前 10 行预览与总行数，不写库")
    public Result<CustomParseResultVO> parse(@AuthenticationPrincipal User user,
                                             @RequestParam("file") MultipartFile file) {
        checkAuth(user);
        return Result.success(customDataSourceService.parse(file));
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "导入自定义数据", description = "按列映射导入 CSV/Excel/JSON 到指定项目，仅项目所有者可用")
    public Result<CustomUploadResultVO> upload(@AuthenticationPrincipal User user,
                                               @RequestParam("file") MultipartFile file,
                                               @RequestParam Long projectId,
                                               @RequestParam String columnMapping) {
        checkAuth(user);
        return Result.success(customDataSourceService.upload(
                user.getId(), projectId, file, columnMapping));
    }

    /**
     * 校验登录态。
     */
    private void checkAuth(User user) {
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
    }
}
