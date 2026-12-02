package com.marketai.backend.handler;

import com.marketai.backend.entity.CompetitorApp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("JsonCompetitorAppsTypeHandler 单元测试")
class JsonCompetitorAppsTypeHandlerTest {

    private final JsonCompetitorAppsTypeHandler handler = new JsonCompetitorAppsTypeHandler();

    @Test
    @DisplayName("合法数组 — 序列化后可完整反序列化")
    void shouldRoundTripLegalArray() throws Exception {
        List<CompetitorApp> apps = List.of(
                new CompetitorApp("微信", "414478124"),
                new CompetitorApp("钉钉", "930531148")
        );

        PreparedStatement ps = mock(PreparedStatement.class);
        handler.setNonNullParameter(ps, 1, apps, null);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(ps).setString(eq(1), captor.capture());

        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("competitor_apps")).thenReturn(captor.getValue());

        List<CompetitorApp> parsed = handler.getNullableResult(rs, "competitor_apps");
        assertThat(parsed).containsExactly(
                new CompetitorApp("微信", "414478124"),
                new CompetitorApp("钉钉", "930531148")
        );
    }

    @Test
    @DisplayName("null 或空串 — 返回空列表")
    void shouldReturnEmptyListForNullOrBlank() throws Exception {
        ResultSet nullRs = mock(ResultSet.class);
        when(nullRs.getString("competitor_apps")).thenReturn(null);
        assertThat(handler.getNullableResult(nullRs, "competitor_apps")).isEmpty();

        ResultSet blankRs = mock(ResultSet.class);
        when(blankRs.getString("competitor_apps")).thenReturn("   ");
        assertThat(handler.getNullableResult(blankRs, "competitor_apps")).isEmpty();

        // JSON 字面量 null 也应回退为空列表
        ResultSet literalNullRs = mock(ResultSet.class);
        when(literalNullRs.getString("competitor_apps")).thenReturn("null");
        assertThat(handler.getNullableResult(literalNullRs, "competitor_apps")).isEmpty();
    }

    @Test
    @DisplayName("非法 JSON — 返回空列表")
    void shouldReturnEmptyListForMalformedJson() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("competitor_apps")).thenReturn("not-json");

        assertThat(handler.getNullableResult(rs, "competitor_apps")).isEmpty();
    }
}
