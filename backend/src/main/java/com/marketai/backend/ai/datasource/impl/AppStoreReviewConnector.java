package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.dto.ProjectFetchResult;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.util.DataSourceHttpException;
import com.marketai.backend.ai.datasource.util.DataSourceRateLimitException;
import com.marketai.backend.ai.datasource.util.HttpUtils;
import com.marketai.backend.ai.datasource.util.RobotsTxtChecker;
import com.marketai.backend.ai.datasource.util.SentimentAnalyzer;
import com.marketai.backend.ai.datasource.util.SourceRateLimiter;
import com.marketai.backend.entity.CompetitorApp;
import com.marketai.backend.entity.Project;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * App Store 评论连接器（真实 RSS）。
 * <p>
 * 数据来源：{@code https://itunes.apple.com/cn/rss/customerreviews/page={page}/id={appId}/sortby=mostrecent/xml}。
 * 项目级连接器：读取 {@link Project#getCompetitorApps()}，逐个 app 抓取最新评论，每个 app 固定输出
 * {@code review_count}、{@code rating_avg}、{@code sentiment_score} 三个点，无评论时三项均为 0。
 * <p>
 * RSS 只返回最近评论，{@code review_count} 是样本数而非全量；{@code rating_avg} 是样本平均分。
 */
@Slf4j
@Component
public class AppStoreReviewConnector implements DataSourceConnector {

    private static final String SOURCE_NAME = "app_store";
    private static final String DEFAULT_BASE_URL = "https://itunes.apple.com";
    private static final String RSS_PATH = "/cn/rss/customerreviews/page=%d/id=%s/sortby=mostrecent/xml";
    private static final String DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final int DEFAULT_PAGE_LIMIT = 3;
    private static final int DEFAULT_MAX_REVIEWS = 50;
    private static final int DEFAULT_RATE_LIMIT_PER_MINUTE = 30;
    private static final String DEFAULT_HEALTH_APP_ID = "414478124";
    private static final int MAX_SAMPLE_REVIEWS = 5;
    private static final int VALUE_SCALE = 2;

    private static final String METRIC_REVIEW_COUNT = "review_count";
    private static final String METRIC_RATING_AVG = "rating_avg";
    private static final String METRIC_SENTIMENT = "sentiment_score";

    private final HttpUtils httpUtils;
    private final SourceRateLimiter rateLimiter;
    private final RobotsTxtChecker robotsTxtChecker;
    private final SentimentAnalyzer sentimentAnalyzer;

    public AppStoreReviewConnector(HttpUtils httpUtils,
                                   SourceRateLimiter rateLimiter,
                                   RobotsTxtChecker robotsTxtChecker,
                                   SentimentAnalyzer sentimentAnalyzer) {
        this.httpUtils = httpUtils;
        this.rateLimiter = rateLimiter;
        this.robotsTxtChecker = robotsTxtChecker;
        this.sentimentAnalyzer = sentimentAnalyzer;
    }

    @Override
    public String getSourceName() {
        return SOURCE_NAME;
    }

    /**
     * 按关键词通过 Apple iTunes Search API 检索相关应用并聚合评分数与评分（无需 API Key）。
     * 用于单关键词实时试抓调试，项目级竞品 App 评论采集请使用 {@link #fetchForProjectResult}。
     */
    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate,
                                      Map<String, Object> config) {
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        String kw = keyword.trim();
        String baseUrl = resolveBaseUrl(config);
        String country = resolveCountry(config);
        String userAgent = resolveUserAgent(config);
        String searchUrl = baseUrl + "/search?term=" + HttpUtils.urlEncode(kw)
                + "&entity=software&country=" + HttpUtils.urlEncode(country) + "&limit=10";

        if (!robotsTxtChecker.isAllowed(searchUrl, userAgent, resolveRespectRobots(config))) {
            throw new IllegalStateException("robots.txt 禁止抓取 App Store 搜索接口");
        }
        rateLimiter.acquire(SOURCE_NAME, resolveRateLimit(config));
        JsonNode root = httpUtils.getJson(searchUrl, Map.of(
                "User-Agent", userAgent,
                "Accept", "application/json, text/plain, */*"));
        JsonNode results = root.path("results");

        long totalRatings = 0;
        double ratingWeightedSum = 0;
        ArrayNode topApps = JsonNodeFactory.instance.arrayNode();
        String firstAppId = null;

        if (results.isArray()) {
            for (JsonNode app : results) {
                long trackId = app.path("trackId").asLong(0);
                String name = app.path("trackName").asText("");
                long ratingCount = app.path("userRatingCount").asLong(0);
                double avgRating = app.path("averageUserRating").asDouble(0.0);
                if (trackId <= 0 || name.isBlank()) continue;

                if (firstAppId == null) {
                    firstAppId = String.valueOf(trackId);
                }
                totalRatings += ratingCount;
                ratingWeightedSum += avgRating * Math.max(1, ratingCount);
                if (topApps.size() < 5) {
                    ObjectNode appNode = JsonNodeFactory.instance.objectNode();
                    appNode.put("trackId", trackId);
                    appNode.put("name", name);
                    appNode.put("seller", app.path("sellerName").asText(""));
                    appNode.put("rating", BigDecimal.valueOf(avgRating).setScale(VALUE_SCALE, RoundingMode.HALF_UP));
                    appNode.put("ratingCount", ratingCount);
                    topApps.add(appNode);
                }
            }
        }

        BigDecimal avgOverall = totalRatings > 0
                ? BigDecimal.valueOf(ratingWeightedSum / totalRatings).setScale(VALUE_SCALE, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(VALUE_SCALE, RoundingMode.HALF_UP);

        ObjectNode raw = JsonNodeFactory.instance.objectNode();
        raw.put("mode", "itunes_search");
        raw.put("country", country);
        raw.put("matchedAppsCount", results.isArray() ? results.size() : 0);
        raw.put("totalCumulativeRatings", totalRatings);
        raw.put("avgRating", avgOverall);
        raw.set("topApps", topApps);

        // 若检索到代表性 App，尝试补充抓 1 页最新 RSS 评论作为证据样本（失败不阻断）
        if (firstAppId != null) {
            try {
                String rssUrl = buildUrl(config, firstAppId, 1);
                if (robotsTxtChecker.isAllowed(rssUrl, userAgent, resolveRespectRobots(config))) {
                    rateLimiter.acquire(SOURCE_NAME, resolveRateLimit(config));
                    String xml = httpUtils.getXml(rssUrl, buildHeaders(userAgent));
                    List<ParsedReview> reviews = parseReviews(xml);
                    ArrayNode samples = raw.putArray("sampleReviews");
                    reviews.stream().limit(MAX_SAMPLE_REVIEWS).forEach(r -> samples.add(r.content()));
                }
            } catch (Exception e) {
                log.debug("[App Store] 关键词试抓补充 RSS 评论失败，忽略: appId={}, err={}", firstAppId, e.getMessage());
            }
        }

        String rawJson = raw.toString();
        LocalDate targetDate = endDate == null ? LocalDate.now() : endDate;
        return List.of(
                TrendDataPoint.builder()
                        .keyword(kw).source(SOURCE_NAME).metricType(METRIC_REVIEW_COUNT)
                        .value(BigDecimal.valueOf(totalRatings)).dataDate(targetDate)
                        .rawData(rawJson).confidence(new BigDecimal("0.90")).build(),
                TrendDataPoint.builder()
                        .keyword(kw).source(SOURCE_NAME).metricType(METRIC_RATING_AVG)
                        .value(avgOverall).dataDate(targetDate)
                        .rawData(rawJson).confidence(new BigDecimal("0.90")).build()
        );
    }

    /**
     * 按项目的竞品 app 列表逐个抓取。
     * <p>
     * 单个 app 的 robots/403/HTTP 失败计入 degradedUnits 并继续；成功 app 的数据点正常返回。
     * 全部 app 都失败且最后一个失败是瞬时的（网络错误/5xx/429/限流）时向上抛出，由采集器重试；
     * 其余永久性降级（robots/403/非法 appId）返回空的降级结果。
     */
    @Override
    public List<TrendDataPoint> fetchForProject(Project project, LocalDate startDate, LocalDate endDate,
                                                Map<String, Object> config) {
        return fetchForProjectResult(project, startDate, endDate, config).getPoints();
    }

    @Override
    public ProjectFetchResult fetchForProjectResult(Project project, LocalDate startDate, LocalDate endDate,
                                                    Map<String, Object> config) {
        if (project == null) {
            return new ProjectFetchResult(List.of(), 0, null);
        }
        if (project.getCompetitorApps() == null || project.getCompetitorApps().isEmpty()) {
            // 未配置竞品 App ID 时，按项目前 3 个关键词通过 iTunes Search API 采集真实应用评分与评分数
            if (project.getKeywords() == null || project.getKeywords().isEmpty()) {
                return new ProjectFetchResult(List.of(), 0, null);
            }
            List<TrendDataPoint> kwPoints = new ArrayList<>();
            int degraded = 0;
            int count = 0;
            for (String kw : project.getKeywords()) {
                if (kw == null || kw.isBlank()) continue;
                if (count >= 3) break;
                count++;
                try {
                    kwPoints.addAll(fetch(kw, startDate, endDate, config));
                } catch (RuntimeException e) {
                    degraded++;
                    log.warn("[App Store] 关键词检索失败: keyword={}, err={}", kw, e.getMessage());
                }
            }
            return new ProjectFetchResult(kwPoints, degraded,
                    degraded > 0 ? "部分关键词检索失败" : null);
        }

        List<TrendDataPoint> points = new ArrayList<>();
        int degradedUnits = 0;
        String degradedReason = null;
        RuntimeException lastFailure = null;
        for (CompetitorApp competitorApp : project.getCompetitorApps()) {
            if (competitorApp == null) {
                degradedUnits++;
                degradedReason = "竞品 app 配置为空";
                continue;
            }
            String appId = competitorApp.getAppId() == null ? "" : competitorApp.getAppId().trim();
            if (!isValidAppId(appId)) {
                degradedUnits++;
                degradedReason = "竞品 appId 非法";
                log.warn("[App Store] 竞品 appId 为空或非法, 跳过: name={}, appId={}",
                        competitorApp.getName(), competitorApp.getAppId());
                continue;
            }
            String name = competitorApp.getName();
            String keyword = name == null || name.isBlank() ? appId : name;
            try {
                points.addAll(fetchApp(keyword, appId, config));
            } catch (RuntimeException e) {
                degradedUnits++;
                degradedReason = "robots/403 或请求失败";
                lastFailure = e;
                log.warn("[App Store] 竞品 app 抓取失败, 跳过: name={}, appId={}, error={}",
                        keyword, appId, e.getMessage());
            }
        }
        // 没有任何 app 成功且最后失败是瞬时错误时向上抛，避免把网络故障伪装成永久降级
        if (points.isEmpty() && lastFailure != null && isTransientFailure(lastFailure)) {
            throw lastFailure;
        }
        return new ProjectFetchResult(points, degradedUnits, degradedReason);
    }

    /** 瞬时失败：网络层错误（-1）、5xx、429 或限流等待超时，值得由采集器重试 */
    private static boolean isTransientFailure(RuntimeException failure) {
        if (failure instanceof DataSourceRateLimitException) {
            return true;
        }
        if (failure instanceof DataSourceHttpException httpException) {
            int statusCode = httpException.getStatusCode();
            return statusCode == -1 || statusCode == 429 || statusCode >= 500;
        }
        return false;
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    /** 用 health_app_id（默认微信）抓第 1 页：feed 可解析为 true，robots/403/异常为 false。 */
    @Override
    public boolean healthCheck(Map<String, Object> config) {
        String appId = resolveHealthAppId(config);
        String url = buildUrl(config, appId, 1);
        String userAgent = resolveUserAgent(config);
        try {
            if (!robotsTxtChecker.isAllowed(url, userAgent, resolveRespectRobots(config))) {
                log.warn("[App Store] robots.txt 禁止抓取, 健康检查判为不健康: url={}", url);
                return false;
            }
            // 健康检查也是一次真实逻辑请求, 同样占用限流令牌
            rateLimiter.acquire(SOURCE_NAME, resolveRateLimit(config));
            String xml = httpUtils.getXml(url, buildHeaders(userAgent));
            Document document = parseDocument(xml);
            Element root = document.getDocumentElement();
            return root != null && "feed".equals(root.getLocalName());
        } catch (RuntimeException e) {
            // 403/网络/解析异常统一视为不健康, 不向上抛
            log.warn("[App Store] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 抓取单个 app 的评论页，直到 page_limit 或 max_reviews 上限。
     */
    private List<TrendDataPoint> fetchApp(String keyword, String appId, Map<String, Object> config) {
        int pageLimit = resolvePositiveInt(config, "page_limit", DEFAULT_PAGE_LIMIT);
        int maxReviews = resolvePositiveInt(config, "max_reviews", DEFAULT_MAX_REVIEWS);
        int rateLimit = resolveRateLimit(config);
        String userAgent = resolveUserAgent(config);
        boolean respectRobots = resolveRespectRobots(config);

        List<String> reviewContents = new ArrayList<>();
        List<String> sampleReviews = new ArrayList<>();
        int reviewCount = 0;
        long ratingSum = 0;

        for (int page = 1; page <= pageLimit && reviewCount < maxReviews; page++) {
            String url = buildUrl(config, appId, page);
            if (!robotsTxtChecker.isAllowed(url, userAgent, respectRobots)) {
                log.warn("[App Store] robots.txt 禁止抓取, 跳过该 app: appId={}, url={}", appId, url);
                // 抛出后由 fetchForProjectResult 计入 degradedUnits，避免被记为成功
                throw new DataSourceHttpException(403, "robots.txt 禁止抓取");
            }
            rateLimiter.acquire(SOURCE_NAME, rateLimit);
            String xml = httpUtils.getXml(url, buildHeaders(userAgent));

            List<ParsedReview> reviews = parseReviews(xml);
            if (reviews.isEmpty()) {
                // 没有更多评论（或只剩 app 元数据 entry），提前结束分页
                break;
            }
            for (ParsedReview review : reviews) {
                if (reviewCount >= maxReviews) {
                    break;
                }
                reviewCount++;
                ratingSum += review.rating();
                reviewContents.add(review.content());
                if (sampleReviews.size() < MAX_SAMPLE_REVIEWS) {
                    sampleReviews.add(review.content());
                }
            }
        }

        if (reviewCount == 0) {
            // 部分中国区应用 Apple 已停止更新旧版 XML RSS 评论流，尝试通过官方 iTunes Lookup API 获取真实累计评分数与均分
            try {
                String lookupUrl = resolveBaseUrl(config) + "/lookup?id=" + appId
                        + "&country=" + HttpUtils.urlEncode(resolveCountry(config));
                JsonNode lookupRoot = httpUtils.getJson(lookupUrl, Map.of(
                        "User-Agent", userAgent,
                        "Accept", "application/json, text/plain, */*"));
                JsonNode results = lookupRoot == null ? null : lookupRoot.path("results");
                if (results != null && results.isArray() && !results.isEmpty()) {
                    JsonNode app = results.get(0);
                    int cumulativeRatings = (int) Math.min(Integer.MAX_VALUE, app.path("userRatingCount").asLong(0));
                    double avg = app.path("averageUserRating").asDouble(0.0);
                    if (cumulativeRatings > 0) {
                        BigDecimal avgBd = BigDecimal.valueOf(avg).setScale(VALUE_SCALE, RoundingMode.HALF_UP);
                        BigDecimal sentiment = BigDecimal.valueOf(Math.min(100.0, Math.max(0.0, avg * 20.0)))
                                .setScale(VALUE_SCALE, RoundingMode.HALF_UP);
                        return buildPoints(keyword, appId, cumulativeRatings, avgBd, sentiment, List.of());
                    }
                }
            } catch (Exception e) {
                log.debug("[App Store] iTunes Lookup 回退失败，回落 0 值点: appId={}, err={}", appId, e.getMessage());
            }
            // 无评论仍需输出三个 0 值点，保证日趋势连续；此时不做情感分析
            return buildPoints(keyword, appId, 0, BigDecimal.ZERO.setScale(VALUE_SCALE),
                    BigDecimal.ZERO, List.of());
        }

        BigDecimal avgRating = BigDecimal.valueOf(ratingSum)
                .divide(BigDecimal.valueOf(reviewCount), VALUE_SCALE, RoundingMode.HALF_UP);
        BigDecimal sentiment = sentimentAnalyzer.analyze(reviewContents, avgRating.doubleValue());
        return buildPoints(keyword, appId, reviewCount, avgRating, sentiment, sampleReviews);
    }

    /** 解析 RSS：只统计带 {@code im:rating} 的 entry，app 元数据 entry 自动跳过。 */
    private static List<ParsedReview> parseReviews(String xml) {
        Document document = parseDocument(xml);
        NodeList entries = document.getElementsByTagNameNS("*", "entry");
        List<ParsedReview> reviews = new ArrayList<>();
        for (int i = 0; i < entries.getLength(); i++) {
            Node node = entries.item(i);
            if (!(node instanceof Element entry)) {
                continue;
            }
            String ratingText = childText(entry, "rating");
            if (ratingText == null || ratingText.isBlank()) {
                continue;
            }
            int rating;
            try {
                rating = Integer.parseInt(ratingText.trim());
            } catch (NumberFormatException e) {
                log.warn("[App Store] 评论评分非法, 跳过该条: rating={}", ratingText);
                continue;
            }
            if (rating < 1 || rating > 5) {
                log.warn("[App Store] 评论评分超出 1-5, 跳过该条: rating={}", rating);
                continue;
            }
            String content = childText(entry, "content");
            if (content == null || content.isBlank()) {
                // content 缺失时回退标题，避免空文本影响情感分析
                content = childText(entry, "title");
            }
            reviews.add(new ParsedReview(rating, content == null ? "" : content.trim()));
        }
        return reviews;
    }

    /** 取第一个同名本地名子元素的文本（namespace-aware，忽略前缀差异）。 */
    private static String childText(Element parent, String localName) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE && localName.equals(node.getLocalName())) {
                return node.getTextContent();
            }
        }
        return null;
    }

    /** 使用 JDK DOM 解析 XML，并关闭 DOCTYPE/外部实体，避免 XXE。 */
    private static Document parseDocument(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            return builder.parse(new InputSource(new StringReader(xml)));
        } catch (Exception e) {
            throw new DataSourceHttpException(-1, "App Store RSS 解析失败", e);
        }
    }

    private List<TrendDataPoint> buildPoints(String keyword, String appId, int reviewCount,
                                             BigDecimal avgRating, BigDecimal sentiment,
                                             List<String> sampleReviews) {
        String rawData = buildRawData(appId, reviewCount, avgRating, sampleReviews);
        return List.of(
                buildPoint(keyword, METRIC_REVIEW_COUNT, BigDecimal.valueOf(reviewCount), rawData),
                buildPoint(keyword, METRIC_RATING_AVG, avgRating, rawData),
                buildPoint(keyword, METRIC_SENTIMENT, sentiment, rawData));
    }

    private TrendDataPoint buildPoint(String keyword, String metricType, BigDecimal value, String rawData) {
        return TrendDataPoint.builder()
                .keyword(keyword)
                .source(SOURCE_NAME)
                .metricType(metricType)
                .value(value)
                .dataDate(LocalDate.now())
                .rawData(rawData)
                .confidence(BigDecimal.ONE)
                .build();
    }

    /** raw_data 固定为 {appId, reviewCount, avgRating, sampleReviews:[前 5 条]} */
    private static String buildRawData(String appId, int reviewCount, BigDecimal avgRating,
                                       List<String> sampleReviews) {
        ObjectNode raw = JsonNodeFactory.instance.objectNode();
        raw.put("appId", appId);
        raw.put("reviewCount", reviewCount);
        raw.put("avgRating", avgRating);
        ArrayNode samples = raw.putArray("sampleReviews");
        sampleReviews.forEach(samples::add);
        return raw.toString();
    }

    private static boolean isValidAppId(String appId) {
        return !appId.isEmpty() && appId.chars().allMatch(Character::isDigit);
    }

    /** base_url 语义为 origin，剥掉结尾斜杠后再拼接固定路径 */
    private static String buildUrl(Map<String, Object> config, String appId, int page) {
        String baseUrl = resolveBaseUrl(config);
        return baseUrl + String.format(RSS_PATH, page, appId);
    }

    private static String resolveBaseUrl(Map<String, Object> config) {
        Object value = config == null ? null : config.get("base_url");
        String baseUrl = value == null || value.toString().isBlank()
                ? DEFAULT_BASE_URL : value.toString().trim();
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        return baseUrl;
    }

    private static String resolveCountry(Map<String, Object> config) {
        Object value = config == null ? null : config.get("country");
        return value == null || value.toString().isBlank() ? "cn" : value.toString().trim();
    }

    private static String resolveUserAgent(Map<String, Object> config) {
        Object value = config == null ? null : config.get("user_agent");
        return value == null || value.toString().isBlank() ? DEFAULT_USER_AGENT : value.toString();
    }

    private static String resolveHealthAppId(Map<String, Object> config) {
        Object value = config == null ? null : config.get("health_app_id");
        if (value == null) {
            return DEFAULT_HEALTH_APP_ID;
        }
        // 配置值可能是 Integer/Long/字符串，统一 String.valueOf 再校验
        String appId = String.valueOf(value).trim();
        return isValidAppId(appId) ? appId : DEFAULT_HEALTH_APP_ID;
    }

    /** 配置值可能来自 JSON/数据库, 类型不固定, 统一按字符串解析并容错 */
    private static int resolveRateLimit(Map<String, Object> config) {
        return resolvePositiveInt(config, "rate_limit_per_minute", DEFAULT_RATE_LIMIT_PER_MINUTE);
    }

    private static int resolvePositiveInt(Map<String, Object> config, String key, int defaultValue) {
        Object value = config == null ? null : config.get(key);
        if (value == null) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(value.toString().trim());
            return parsed > 0 ? parsed : defaultValue;
        } catch (NumberFormatException e) {
            log.warn("[App Store] {} 配置非法, 使用默认值 {}: {}", key, defaultValue, value);
            return defaultValue;
        }
    }

    /** 配置值可能是 Boolean 或字符串/数字, 统一容错解析 */
    private static boolean resolveRespectRobots(Map<String, Object> config) {
        Object value = config == null ? null : config.get("respect_robots_txt");
        if (value == null) {
            return true;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        String text = value.toString().trim();
        return !("false".equalsIgnoreCase(text) || "0".equals(text)
                || "no".equalsIgnoreCase(text) || "off".equalsIgnoreCase(text));
    }

    private static Map<String, String> buildHeaders(String userAgent) {
        return Map.of(
                "User-Agent", userAgent,
                "Accept", "application/xml, text/xml, */*");
    }

    /** 解析后的单条评论：评分 + 用于情感分析的文本 */
    private record ParsedReview(int rating, String content) {
    }
}
