package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hrrag.common.BizException;
import com.hrrag.common.PageResult;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.ChatMessage;
import com.hrrag.entity.ChatMessageSource;
import com.hrrag.entity.ChatSession;
import com.hrrag.entity.HallLike;
import com.hrrag.entity.HallPost;
import com.hrrag.entity.HallReport;
import com.hrrag.mapper.ChatMessageMapper;
import com.hrrag.mapper.ChatMessageSourceMapper;
import com.hrrag.mapper.ChatSessionMapper;
import com.hrrag.mapper.HallLikeMapper;
import com.hrrag.mapper.HallPostMapper;
import com.hrrag.mapper.HallReportMapper;
import com.hrrag.mapper.StatsMapper;
import com.hrrag.security.LoginUser;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 问答大厅服务（策展式广场，不是论坛）。
 *
 * <p><b>为什么不做自由发帖：</b>毕设场景下用户是业主，没有义务也没有能力产出规范级答案；
 * 放任发帖只会让大厅变成谣言集散地。这里的定位是"策展"：
 * 内容只能来自系统内已生成、带引用来源的高质量回答，用户申请公开 → 管理员审核精选，
 * 从源头保证每一条内容都能回查到国标原文。核心交互是"一键同问"，
 * 而不是评论盖楼 —— 业主真正想要的是答案，不是社交。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HallService {

    private final HallPostMapper postMapper;
    private final HallLikeMapper likeMapper;
    private final HallReportMapper reportMapper;
    private final ChatMessageMapper messageMapper;
    private final ChatSessionMapper sessionMapper;
    private final ChatMessageSourceMapper sourceMapper;
    private final FavoriteService favoriteService;
    private final StatsMapper statsMapper;
    private final ObjectMapper objectMapper;

    /* ------------------------------ 大厅（登录用户） ------------------------------ */

    /** 大厅列表：hot=热度（时间衰减），new=最新 */
    public PageResult<Views.HallPostView> page(long current, long size, String category, String keyword,
                                               String sort) {
        Page<HallPost> page = "new".equalsIgnoreCase(sort)
                ? postMapper.selectLatest(new Page<>(current, size), blankToNull(category), blankToNull(keyword))
                : postMapper.selectHot(new Page<>(current, size), blankToNull(category), blankToNull(keyword));
        return PageResult.of(page, p -> toView(p, flagsOf(page.getRecords())));
    }

    /** 详情：浏览数自增（作者本人和管理员查看不计入） */
    public Views.HallPostView detail(Long id) {
        HallPost post = requirePost(id);
        LoginUser user = SecurityUtils.currentUser();
        boolean owner = Objects.equals(post.getUserId(), user.getId());
        if (!"PUBLISHED".equals(post.getStatus()) && !owner && !user.isAdmin()) {
            throw new BizException(ResultCode.NOT_FOUND, "问答不存在或未公开");
        }
        if ("PUBLISHED".equals(post.getStatus()) && !owner) {
            postMapper.increaseView(id);
            post.setViewCount((post.getViewCount() == null ? 0 : post.getViewCount()) + 1);
        }
        return toView(post, flagsOf(List.of(post)));
    }

    /** 我公开过的问答（含审核中/未通过，自己能看到状态） */
    public PageResult<Views.HallPostView> myPosts(long current, long size) {
        Page<HallPost> page = postMapper.selectMine(new Page<>(current, size), SecurityUtils.currentUserId());
        return PageResult.of(page, p -> toView(p, flagsOf(page.getRecords())));
    }

    /**
     * 申请把某条回答公开到大厅。
     *
     * <p>只允许公开"自己的、带引用的"回答：无引用的回答是模型自由发挥，
     * 公开出去等于把幻觉放大给所有业主，这是绝对不能开的口子。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public Long publish(Requests.HallPublishReq req) {
        Long userId = SecurityUtils.currentUserId();
        ChatMessage message = messageMapper.selectById(req.messageId());
        if (message == null || !"assistant".equals(message.getRole())) {
            throw new BizException(ResultCode.NOT_FOUND, "回答不存在");
        }
        ChatSession session = sessionMapper.selectById(message.getSessionId());
        if (session == null || !Objects.equals(session.getUserId(), userId)) {
            throw new BizException(ResultCode.FORBIDDEN, "只能公开自己的问答");
        }
        List<ChatMessageSource> sources = sourceMapper.selectList(Wrappers.<ChatMessageSource>lambdaQuery()
                .eq(ChatMessageSource::getMessageId, message.getId())
                .orderByAsc(ChatMessageSource::getRankNo));
        if (sources.isEmpty()) {
            throw new BizException(ResultCode.BAD_REQUEST, "该回答没有引用依据，不能公开到大厅");
        }
        Long duplicated = postMapper.selectCount(Wrappers.<HallPost>lambdaQuery()
                .eq(HallPost::getMessageId, message.getId())
                .ne(HallPost::getStatus, "REJECTED"));
        if (duplicated != null && duplicated > 0) {
            throw new BizException(ResultCode.BAD_REQUEST, "该回答已提交过，请勿重复申请");
        }
        HallPost post = new HallPost();
        post.setSessionId(session.getId());
        post.setMessageId(message.getId());
        post.setUserId(userId);
        post.setAnonymous(req.anonymous() == null || req.anonymous() ? 1 : 0);
        post.setQuestion(truncate(questionOf(session.getId(), message.getId()), 300));
        post.setAnswer(message.getContent());
        post.setSourcesJson(sourcesJson(sources));
        post.setCategory(blankToNull(req.category()));
        post.setTags(blankToNull(req.tags()));
        post.setLikeCount(0);
        post.setViewCount(0);
        post.setFavCount(0);
        post.setStatus("PENDING");
        post.setFeatured(0);
        postMapper.insert(post);
        log.info("用户[{}]申请公开回答[{}]，大厅记录[{}]待审核", userId, message.getId(), post.getId());
        return post.getId();
    }

    /** 点赞/取消点赞（切换） */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> toggleLike(Long id) {
        HallPost post = requirePost(id);
        if (!"PUBLISHED".equals(post.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "该问答尚未公开");
        }
        Long userId = SecurityUtils.currentUserId();
        HallLike exists = likeMapper.selectOne(Wrappers.<HallLike>lambdaQuery()
                .eq(HallLike::getPostId, id).eq(HallLike::getUserId, userId).last("LIMIT 1"));
        boolean liked;
        if (exists != null) {
            likeMapper.deleteById(exists.getId());
            postMapper.changeLike(id, -1);
            liked = false;
        } else {
            HallLike like = new HallLike();
            like.setPostId(id);
            like.setUserId(userId);
            likeMapper.insert(like);
            postMapper.changeLike(id, 1);
            liked = true;
        }
        HallPost latest = postMapper.selectById(id);
        Map<String, Object> result = new HashMap<>();
        result.put("liked", liked);
        result.put("likeCount", latest == null || latest.getLikeCount() == null ? 0 : latest.getLikeCount());
        return result;
    }

    /** 举报：同一个人对同一条内容只留一条未处理举报，避免刷量 */
    public void report(Long id, String reason) {
        HallPost post = requirePost(id);
        Long userId = SecurityUtils.currentUserId();
        Long exists = reportMapper.selectCount(Wrappers.<HallReport>lambdaQuery()
                .eq(HallReport::getPostId, id)
                .eq(HallReport::getUserId, userId)
                .eq(HallReport::getStatus, "OPEN"));
        if (exists != null && exists > 0) {
            throw new BizException(ResultCode.BAD_REQUEST, "您已举报过该内容，我们正在处理");
        }
        HallReport report = new HallReport();
        report.setPostId(id);
        report.setUserId(userId);
        report.setReason(truncate(reason, 300));
        report.setStatus("OPEN");
        reportMapper.insert(report);
        log.info("大厅问答[{}]（{}）被用户[{}]举报：{}", id, post.getQuestion(), userId, reason);
    }

    /** 规范热度榜：被引用最多的文档，由真实问答聚合，零人工维护 */
    public List<Map<String, Object>> hotDocs(int limit) {
        return statsMapper.selectTopCitedDocs(Math.max(1, Math.min(limit, 20)));
    }

    /** 举报列表（管理员待办） */
    public List<Map<String, Object>> openReports(int limit) {
        List<HallReport> reports = reportMapper.selectList(Wrappers.<HallReport>lambdaQuery()
                .eq(HallReport::getStatus, "OPEN")
                .orderByDesc(HallReport::getId)
                .last("LIMIT " + Math.max(1, Math.min(limit, 50))));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (HallReport report : reports) {
            HallPost post = postMapper.selectById(report.getPostId());
            Map<String, Object> row = new HashMap<>();
            row.put("id", report.getId());
            row.put("postId", report.getPostId());
            row.put("reason", report.getReason());
            row.put("createTime", report.getCreateTime());
            row.put("question", post == null ? "（内容已删除）" : post.getQuestion());
            rows.add(row);
        }
        return rows;
    }

    /* ------------------------------ 后台审核 ------------------------------ */

    public PageResult<Views.HallPostView> adminPage(long current, long size, String status, String keyword) {
        Page<HallPost> page = postMapper.selectByStatus(new Page<>(current, size),
                StringUtils.hasText(status) ? status : "PENDING", blankToNull(keyword));
        return PageResult.of(page, p -> toView(p, flagsOf(page.getRecords())));
    }

    /** 审核：通过则公开（可同时设为精选），驳回则记录意见 */
    public void review(Long id, Requests.HallReviewReq req) {
        HallPost post = requirePost(id);
        if ("PUBLISHED".equals(post.getStatus()) && Boolean.TRUE.equals(req.pass())) {
            // 已公开的内容允许调整分类/精选状态，但不再走"审核通过"流程
            updateEditorial(post, req);
            return;
        }
        LoginUser reviewer = SecurityUtils.currentUser();
        post.setReviewerId(reviewer.getId());
        post.setReviewRemark(truncate(req.remark(), 300));
        if (Boolean.TRUE.equals(req.pass())) {
            post.setStatus("PUBLISHED");
            if (StringUtils.hasText(req.category())) {
                post.setCategory(req.category());
            }
            post.setFeatured(Boolean.TRUE.equals(req.featured()) ? 1 : 0);
        } else {
            post.setStatus("REJECTED");
        }
        postMapper.updateById(post);
    }

    /** 下架/恢复（管理端对已公开内容的处置手段） */
    public void changeStatus(Long id, String status) {
        if (!List.of("PUBLISHED", "HIDDEN").contains(status)) {
            throw new BizException(ResultCode.BAD_REQUEST, "不支持的状态：" + status);
        }
        HallPost post = requirePost(id);
        post.setStatus(status);
        postMapper.updateById(post);
    }

    /** 管理端直接改分类/精选 */
    public void editorial(Long id, String category, Boolean featured) {
        HallPost post = requirePost(id);
        if (StringUtils.hasText(category)) {
            post.setCategory(category);
        }
        if (featured != null) {
            post.setFeatured(featured ? 1 : 0);
        }
        postMapper.updateById(post);
    }

    /** 大厅概览数字（管理看板卡片） */
    public Map<String, Object> stats() {
        Map<String, Object> map = new HashMap<>();
        map.put("published", count("PUBLISHED"));
        map.put("pending", count("PENDING"));
        map.put("hidden", count("HIDDEN"));
        map.put("rejected", count("REJECTED"));
        return map;
    }

    /* ------------------------------ 私有 ------------------------------ */

    private long count(String status) {
        Long c = postMapper.selectCount(Wrappers.<HallPost>lambdaQuery().eq(HallPost::getStatus, status));
        return c == null ? 0 : c;
    }

    private void updateEditorial(HallPost post, Requests.HallReviewReq req) {
        if (StringUtils.hasText(req.category())) {
            post.setCategory(req.category());
        }
        if (req.featured() != null) {
            post.setFeatured(req.featured() ? 1 : 0);
        }
        postMapper.updateById(post);
    }

    private HallPost requirePost(Long id) {
        HallPost post = postMapper.selectById(id);
        if (post == null) {
            throw new BizException(ResultCode.NOT_FOUND, "问答不存在");
        }
        return post;
    }

    /** 批量取出"我赞过 / 我收藏过"的集合，一次性查完 */
    private Flags flagsOf(List<HallPost> posts) {
        if (posts.isEmpty()) {
            return new Flags(Set.of(), Set.of());
        }
        List<Long> ids = posts.stream().map(HallPost::getId).toList();
        Set<Long> liked = new HashSet<>(likeMapper.selectLikedPostIds(SecurityUtils.currentUserId(), ids));
        Set<Long> faved = favoriteService.favedHallIds(ids);
        return new Flags(liked, faved);
    }

    private record Flags(Set<Long> liked, Set<Long> faved) {
    }

    private Views.HallPostView toView(HallPost p, Flags flags) {
        boolean anonymous = Integer.valueOf(1).equals(p.getAnonymous());
        Long currentUserId = SecurityUtils.currentUserId();
        boolean mine = Objects.equals(p.getUserId(), currentUserId);
        return new Views.HallPostView(p.getId(), p.getSessionId(), p.getMessageId(), p.getUserId(),
                authorName(p, anonymous), anonymous, mine, p.getQuestion(), p.getAnswer(),
                parseSources(p.getSourcesJson()), p.getCategory(), p.getTags(),
                p.getLikeCount(), p.getViewCount(), p.getFavCount(), p.getStatus(),
                Views.hallStatusText(p.getStatus()), Integer.valueOf(1).equals(p.getFeatured()),
                flags.liked().contains(p.getId()), flags.faved().contains(p.getId()), p.getCreateTime());
    }

    /** 匿名展示规则：业主 L***（保留首字母），管理员与作者本人看得到"我" */
    private String authorName(HallPost post, boolean anonymous) {
        Long currentUserId = SecurityUtils.currentUserId();
        boolean mine = Objects.equals(post.getUserId(), currentUserId);
        if (!anonymous) {
            return "业主 " + post.getUserId();
        }
        if (mine) {
            return "我";
        }
        return "业主 #" + post.getUserId();
    }

    private String questionOf(Long sessionId, Long beforeMessageId) {
        List<ChatMessage> questions = messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId)
                .eq(ChatMessage::getRole, "user")
                .lt(ChatMessage::getId, beforeMessageId)
                .orderByDesc(ChatMessage::getId)
                .last("LIMIT 1"));
        return questions.isEmpty() ? "家装规范咨询" : questions.get(0).getContent();
    }

    private String sourcesJson(List<ChatMessageSource> sources) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (ChatMessageSource s : sources) {
            Map<String, Object> item = new HashMap<>();
            item.put("rankNo", s.getRankNo());
            item.put("docTitle", s.getDocTitle());
            item.put("docNo", s.getDocNo());
            item.put("snippet", truncate(s.getSnippet(), 300));
            list.add(item);
        }
        try {
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            log.warn("大厅引用快照序列化失败：{}", e.getMessage());
            return null;
        }
    }

    private List<Map<String, Object>> parseSources(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static String truncate(String text, int max) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        String flat = text.trim();
        return flat.length() <= max ? flat : flat.substring(0, max) + "…";
    }
}
