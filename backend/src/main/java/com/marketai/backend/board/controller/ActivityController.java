package com.marketai.backend.board.controller;

import com.marketai.backend.board.service.ActivityService;
import com.marketai.backend.board.vo.ActivityLogVO;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.Role;
import com.marketai.backend.security.RequireRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 活动流 V2 接口。
 */
@RestController
@RequestMapping("/api/v2/activities")
@RequiredArgsConstructor
@Tag(name = "活动流", description = "团队看板活动流查询")
public class ActivityController {

    private final ActivityService activityService;

    @GetMapping
    @RequireRole(Role.VIEWER)
    @Operation(summary = "查询活动流", description = "按团队返回倒序活动流，id 游标分页，可按实体筛选")
    public Result<Map<String, Object>> listActivities(@RequestParam Long teamId,
                                                      @RequestParam(defaultValue = "20") int limit,
                                                      @RequestParam(required = false) Long beforeId,
                                                      @RequestParam(required = false) String entityType,
                                                      @RequestParam(required = false) Long entityId) {
        List<ActivityLogVO> items = activityService.list(teamId, limit, beforeId, entityType, entityId);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", items);
        // 返回条数等于请求 limit 时认为还有下一页
        data.put("hasMore", items.size() == limit);
        return Result.success(data);
    }
}
