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
import com.hrrag.entity.FavoriteFolder;
import com.hrrag.entity.HallPost;
import com.hrrag.entity.KbChunk;
import com.hrrag.entity.UserFavorite;
import com.hrrag.mapper.ChatMessageMapper;
import com.hrrag.mapper.ChatMessageSourceMapper;
import com.hrrag.mapper.ChatSessionMapper;
import com.hrrag.mapper.FavoriteFolderMapper;
import com.hrrag.mapper.HallPostMapper;
import com.hrrag.mapper.KbChunkMapper;
import com.hrrag.mapper.UserFavoriteMapper;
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
 * 个人收藏服务。
 *
 * <p><b>设计要点（半快照）：</b>收藏时同时写入"目标 ID"和"标题/正文/引用"的快照。
 * 这样原会话被删除后收藏仍可阅读（不会变成死链），同时保留 {@code sessionId/messageId}
 * 支持"回跳原对话"。读取时用 {@code available} 标记原对象是否还存在，
 * 前端据此决定"查看原对话"按钮是否可点。</p>
 *
 * <p><b>可信快照：</b>本服务<b>不接受</b>前端传来的标题与正文，全部按 targetType 回查数据库生成，
 * 防止用户篡改内容后当作"系统结论"收藏传播。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FavoriteService {

    /** 默认收藏夹名称 */
    private static final String DEFAULT_FOLDER = "我的收藏";

    private final UserFavoriteMapper favoriteMapper;
    private final FavoriteFolderMapper folderMapper;
    private final ChatMessageMapper messageMapper;
    private final ChatSessionMapper sessionMapper;
    private final ChatMessageSourceMapper sourceMapper;
    private final KbChunkMapper chunkMapper;
    private final HallPostMapper hallPostMapper;
    private final ObjectMapper objectMapper;

    /* ------------------------------ 收藏夹 ------------------------------ */

    /** 我的收藏夹（含条目数；首次调用自动创建默认夹） */
    public List<Views.FolderView> folders() {
        Long userId = SecurityUtils.currentUserId();
        ensureDefaultFolder(userId);
        List<FavoriteFolder> folders = folderMapper.selectList(Wrappers.<FavoriteFolder>lambdaQuery()
                .eq(FavoriteFolder::getUserId, userId)
                .orderByDesc(FavoriteFolder::getIsDefault)
                .orderByAsc(FavoriteFolder::getSortNo)
                .orderByAsc(FavoriteFolder::getId));
        Map<Long, Long> counts = new HashMap<>();
        long uncategorized = 0;
        for (Map<String, Object> row : favoriteMapper.countByFolder(userId)) {
            Object folderId = row.get("folderId");
            long total = toLong(row.get("total"));
            if (folderId == null) {
                uncategorized = total;
            } else {
                counts.put(toLong(folderId), total);
            }
        }
        List<Views.FolderView> views = new ArrayList<>();
        for (FavoriteFolder f : folders) {
            views.add(new Views.FolderView(f.getId(), f.getName(), f.getIsDefault(), f.getSortNo(),
                    counts.getOrDefault(f.getId(), 0L)));
        }
        if (uncategorized > 0) {
            // 未分类不是真实记录，id 用 null 表示，前端点击即查全部未分组收藏
            views.add(new Views.FolderView(null, "未分类", 0, 999, uncategorized));
        }
        return views;
    }

    public Long createFolder(String name) {
        Long userId = SecurityUtils.currentUserId();
        String trimmed = name.trim();
        Long exists = folderMapper.selectCount(Wrappers.<FavoriteFolder>lambdaQuery()
                .eq(FavoriteFolder::getUserId, userId).eq(FavoriteFolder::getName, trimmed));
        if (exists != null && exists > 0) {
            throw new BizException(ResultCode.BAD_REQUEST, "已存在同名收藏夹");
        }
        FavoriteFolder folder = new FavoriteFolder();
        folder.setUserId(userId);
        folder.setName(trimmed);
        folder.setSortNo(0);
        folder.setIsDefault(0);
        folderMapper.insert(folder);
        return folder.getId();
    }

    public void renameFolder(Long id, String name) {
        FavoriteFolder folder = requireFolder(id);
        if (Integer.valueOf(1).equals(folder.getIsDefault())) {
            throw new BizException(ResultCode.BAD_REQUEST, "默认收藏夹不可重命名");
        }
        folder.setName(name.trim());
        folderMapper.updateById(folder);
    }

    /** 删除收藏夹：夹内条目移动为"未分类"而不是删除，避免误删用户的收藏 */
    @Transactional(rollbackFor = Exception.class)
    public void deleteFolder(Long id) {
        FavoriteFolder folder = requireFolder(id);
        if (Integer.valueOf(1).equals(folder.getIsDefault())) {
            throw new BizException(ResultCode.BAD_REQUEST, "默认收藏夹不可删除");
        }
        // 夹内条目改为"未分类"，不随收藏夹一起删除
        favoriteMapper.update(null, Wrappers.<UserFavorite>lambdaUpdate()
                .eq(UserFavorite::getUserId, folder.getUserId())
                .eq(UserFavorite::getFolderId, id)
                .set(UserFavorite::getFolderId, null));
        folderMapper.deleteById(id);
    }

    /* ------------------------------ 收藏条目 ------------------------------ */

    /**
     * 新增收藏（幂等）：已收藏过则只更新分组/备注，返回同一条记录 ID。
     */
    public Long add(Requests.FavoriteAddReq req) {
        Long userId = SecurityUtils.currentUserId();
        ensureDefaultFolder(userId);
        String type = req.targetType().toUpperCase();
        Long folderId = req.folderId() == null ? null : requireFolder(req.folderId()).getId();

        UserFavorite exists = favoriteMapper.selectOne(Wrappers.<UserFavorite>lambdaQuery()
                .eq(UserFavorite::getUserId, userId)
                .eq(UserFavorite::getTargetType, type)
                .eq(UserFavorite::getTargetId, req.targetId())
                .last("LIMIT 1"));
        if (exists != null) {
            if (folderId != null || StringUtils.hasText(req.note()) || StringUtils.hasText(req.tags())) {
                if (folderId != null) {
                    exists.setFolderId(folderId);
                }
                if (StringUtils.hasText(req.note())) {
                    exists.setNote(req.note());
                }
                if (StringUtils.hasText(req.tags())) {
                    exists.setTags(req.tags());
                }
                favoriteMapper.updateById(exists);
            }
            return exists.getId();
        }

        UserFavorite favorite = buildSnapshot(userId, type, req.targetId());
        favorite.setFolderId(folderId);
        favorite.setNote(req.note());
        favorite.setTags(req.tags());
        favoriteMapper.insert(favorite);
        if ("HALL".equals(type)) {
            hallPostMapper.changeFav(req.targetId(), 1);
        }
        return favorite.getId();
    }

    public void update(Long id, Requests.FavoriteUpdateReq req) {
        UserFavorite favorite = requireOwn(id);
        if (req.folderId() != null) {
            favorite.setFolderId(requireFolder(req.folderId()).getId());
        }
        favorite.setNote(req.note());
        favorite.setTags(req.tags());
        favoriteMapper.updateById(favorite);
    }

    /** 删除收藏 */
    public void remove(Long id) {
        UserFavorite favorite = requireOwn(id);
        favoriteMapper.deleteById(id);
        if ("HALL".equals(favorite.getTargetType())) {
            hallPostMapper.changeFav(favorite.getTargetId(), -1);
        }
    }

    /** 按目标取消收藏（问答页"已收藏"按钮再次点击时用） */
    public void removeByTarget(String targetType, Long targetId) {
        Long userId = SecurityUtils.currentUserId();
        UserFavorite favorite = favoriteMapper.selectOne(Wrappers.<UserFavorite>lambdaQuery()
                .eq(UserFavorite::getUserId, userId)
                .eq(UserFavorite::getTargetType, targetType.toUpperCase())
                .eq(UserFavorite::getTargetId, targetId)
                .last("LIMIT 1"));
        if (favorite != null) {
            remove(favorite.getId());
        }
    }

    /**
     * 我的收藏分页。
     *
     * @param folderId 收藏夹 ID；{@code null}=全部，{@code -1}=未分类（用负数做哨兵，
     *                 因为 null 已经被"不筛选"占用，前端需要一个能表达"只看未分类"的值）
     */
    public PageResult<Views.FavoriteView> page(long current, long size, Long folderId, String targetType,
                                               String keyword) {
        Long userId = SecurityUtils.currentUserId();
        boolean uncategorized = folderId != null && folderId < 0;
        Page<UserFavorite> page = favoriteMapper.selectPage(new Page<>(current, size),
                Wrappers.<UserFavorite>lambdaQuery()
                        .eq(UserFavorite::getUserId, userId)
                        .eq(folderId != null && !uncategorized, UserFavorite::getFolderId, folderId)
                        .isNull(uncategorized, UserFavorite::getFolderId)
                        .eq(StringUtils.hasText(targetType), UserFavorite::getTargetType,
                                targetType == null ? null : targetType.toUpperCase())
                        .and(StringUtils.hasText(keyword), w -> w
                                .like(UserFavorite::getTitle, keyword)
                                .or().like(UserFavorite::getExcerpt, keyword)
                                .or().like(UserFavorite::getTags, keyword))
                        .orderByDesc(UserFavorite::getCreateTime)
                        .orderByDesc(UserFavorite::getId));
        List<UserFavorite> records = page.getRecords();
        Map<Long, String> folderNames = folderNameMap(userId);
        Map<String, Boolean> available = availability(records);
        return PageResult.of(page, f -> toView(f, folderNames, available));
    }

    /** 单条收藏详情 */
    public Views.FavoriteView detail(Long id) {
        UserFavorite favorite = requireOwn(id);
        return toView(favorite, folderNameMap(favorite.getUserId()),
                availability(List.of(favorite)));
    }

    /** 某目标是否已收藏（问答页渲染"收藏/已收藏"） */
    public Map<String, Object> status(String targetType, Long targetId) {
        Long userId = SecurityUtils.currentUserId();
        UserFavorite favorite = favoriteMapper.selectOne(Wrappers.<UserFavorite>lambdaQuery()
                .eq(UserFavorite::getUserId, userId)
                .eq(UserFavorite::getTargetType, targetType.toUpperCase())
                .eq(UserFavorite::getTargetId, targetId)
                .last("LIMIT 1"));
        Map<String, Object> result = new HashMap<>();
        result.put("faved", favorite != null);
        result.put("favoriteId", favorite == null ? null : favorite.getId());
        return result;
    }

    /** 收藏总览（个人中心展示） */
    public long countOfMine() {
        Long count = favoriteMapper.selectCount(Wrappers.<UserFavorite>lambdaQuery()
                .eq(UserFavorite::getUserId, SecurityUtils.currentUserId()));
        return count == null ? 0 : count;
    }

    /** 某组大厅问答里我收藏过的 ID 集合（大厅列表批量标记） */
    public Set<Long> favedHallIds(List<Long> postIds) {
        if (postIds == null || postIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(favoriteMapper.selectFavedTargetIds(
                SecurityUtils.currentUserId(), "HALL", postIds));
    }

    /* ------------------------------ 私有：快照构建 ------------------------------ */

    private UserFavorite buildSnapshot(Long userId, String type, Long targetId) {
        UserFavorite favorite = new UserFavorite();
        favorite.setUserId(userId);
        favorite.setTargetType(type);
        favorite.setTargetId(targetId);
        switch (type) {
            case "MESSAGE" -> snapshotMessage(favorite, targetId, userId);
            case "SESSION" -> snapshotSession(favorite, targetId, userId);
            case "CHUNK" -> snapshotChunk(favorite, targetId);
            case "HALL" -> snapshotHall(favorite, targetId, userId);
            default -> throw new BizException(ResultCode.BAD_REQUEST, "不支持的收藏类型：" + type);
        }
        return favorite;
    }

    private void snapshotMessage(UserFavorite favorite, Long messageId, Long userId) {
        ChatMessage message = messageMapper.selectById(messageId);
        if (message == null || !"assistant".equals(message.getRole())) {
            throw new BizException(ResultCode.NOT_FOUND, "回答不存在或已删除");
        }
        ChatSession session = requireOwnSession(message.getSessionId(), userId);
        favorite.setSessionId(session.getId());
        favorite.setMessageId(message.getId());
        String question = latestQuestion(message.getSessionId(), message.getId());
        favorite.setTitle(truncate(StringUtils.hasText(question) ? question : session.getTitle(), 200));
        favorite.setExcerpt(truncate(message.getContent(), 2000));
        favorite.setSourcesJson(sourcesJson(message.getId()));
    }

    private void snapshotSession(UserFavorite favorite, Long sessionId, Long userId) {
        ChatSession session = requireOwnSession(sessionId, userId);
        favorite.setSessionId(session.getId());
        favorite.setTitle(truncate(session.getTitle(), 200));
        List<ChatMessage> messages = messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId)
                .eq(ChatMessage::getRole, "assistant")
                .orderByAsc(ChatMessage::getId)
                .last("LIMIT 1"));
        String excerpt = messages.isEmpty() ? "（该会话暂无回答）" : messages.get(0).getContent();
        favorite.setExcerpt(truncate(excerpt, 2000));
    }

    private void snapshotChunk(UserFavorite favorite, Long chunkId) {
        KbChunk chunk = chunkMapper.selectById(chunkId);
        if (chunk == null) {
            throw new BizException(ResultCode.CHUNK_NOT_FOUND);
        }
        String docTitle = StringUtils.hasText(chunk.getDocTitle()) ? chunk.getDocTitle() : "知识库文档";
        favorite.setTitle(truncate(docTitle + " · 第" + (chunk.getChunkIndex() == null ? 1 : chunk.getChunkIndex() + 1)
                + "段", 200));
        favorite.setExcerpt(truncate(chunk.getContent(), 2000));
    }

    private void snapshotHall(UserFavorite favorite, Long postId, Long userId) {
        HallPost post = hallPostMapper.selectById(postId);
        if (post == null || (!"PUBLISHED".equals(post.getStatus()) && !Objects.equals(post.getUserId(), userId))) {
            throw new BizException(ResultCode.NOT_FOUND, "大厅问答不存在或未公开");
        }
        favorite.setSessionId(post.getSessionId());
        favorite.setMessageId(post.getMessageId());
        favorite.setTitle(truncate(post.getQuestion(), 200));
        favorite.setExcerpt(truncate(post.getAnswer(), 2000));
        favorite.setSourcesJson(post.getSourcesJson());
    }

    /* ------------------------------ 私有：读取转换 ------------------------------ */

    private Views.FavoriteView toView(UserFavorite f, Map<Long, String> folderNames,
                                      Map<String, Boolean> available) {
        String key = f.getTargetType() + ":" + f.getTargetId();
        return new Views.FavoriteView(f.getId(), f.getFolderId(),
                f.getFolderId() == null ? "未分类" : folderNames.getOrDefault(f.getFolderId(), "未分类"),
                f.getTargetType(), Views.favoriteTypeText(f.getTargetType()), f.getTargetId(),
                f.getSessionId(), f.getMessageId(), f.getTitle(), f.getExcerpt(),
                parseSources(f.getSourcesJson()), f.getNote(), f.getTags(),
                available.getOrDefault(key, false), f.getCreateTime());
    }

    /** 批量判断原对象是否还在：按类型各查一次，避免逐条查询 */
    private Map<String, Boolean> availability(List<UserFavorite> favorites) {
        Map<String, Boolean> result = new HashMap<>();
        if (favorites.isEmpty()) {
            return result;
        }
        Map<String, List<Long>> grouped = new HashMap<>();
        for (UserFavorite f : favorites) {
            grouped.computeIfAbsent(f.getTargetType(), k -> new ArrayList<>()).add(f.getTargetId());
        }
        grouped.forEach((type, ids) -> {
            Set<Long> alive = switch (type) {
                case "MESSAGE" -> new HashSet<>(messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                        .select(ChatMessage::getId).in(ChatMessage::getId, ids))
                        .stream().map(ChatMessage::getId).toList());
                case "SESSION" -> new HashSet<>(sessionMapper.selectList(Wrappers.<ChatSession>lambdaQuery()
                        .select(ChatSession::getId).in(ChatSession::getId, ids))
                        .stream().map(ChatSession::getId).toList());
                case "CHUNK" -> new HashSet<>(chunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                        .select(KbChunk::getId).in(KbChunk::getId, ids))
                        .stream().map(KbChunk::getId).toList());
                case "HALL" -> new HashSet<>(hallPostMapper.selectList(Wrappers.<HallPost>lambdaQuery()
                        .select(HallPost::getId).in(HallPost::getId, ids))
                        .stream().map(HallPost::getId).toList());
                default -> Set.<Long>of();
            };
            for (Long id : ids) {
                result.put(type + ":" + id, alive.contains(id));
            }
        });
        return result;
    }

    private Map<Long, String> folderNameMap(Long userId) {
        Map<Long, String> map = new HashMap<>();
        for (FavoriteFolder f : folderMapper.selectList(Wrappers.<FavoriteFolder>lambdaQuery()
                .eq(FavoriteFolder::getUserId, userId))) {
            map.put(f.getId(), f.getName());
        }
        return map;
    }

    /** 引用快照：只保留展示必需字段，控制体积 */
    private String sourcesJson(Long messageId) {
        List<ChatMessageSource> sources = sourceMapper.selectList(Wrappers.<ChatMessageSource>lambdaQuery()
                .eq(ChatMessageSource::getMessageId, messageId)
                .orderByAsc(ChatMessageSource::getRankNo));
        if (sources.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (ChatMessageSource s : sources) {
            Map<String, Object> item = new HashMap<>();
            item.put("rankNo", s.getRankNo());
            item.put("docTitle", s.getDocTitle());
            item.put("docNo", s.getDocNo());
            item.put("snippet", truncate(s.getSnippet(), 300));
            item.put("score", s.getScore());
            list.add(item);
        }
        try {
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            log.warn("引用快照序列化失败：{}", e.getMessage());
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

    /* ------------------------------ 私有：校验与工具 ------------------------------ */

    private FavoriteFolder requireFolder(Long id) {
        FavoriteFolder folder = folderMapper.selectById(id);
        if (folder == null || !Objects.equals(folder.getUserId(), SecurityUtils.currentUserId())) {
            throw new BizException(ResultCode.NOT_FOUND, "收藏夹不存在");
        }
        return folder;
    }

    private UserFavorite requireOwn(Long id) {
        UserFavorite favorite = favoriteMapper.selectById(id);
        if (favorite == null) {
            throw new BizException(ResultCode.NOT_FOUND, "收藏不存在");
        }
        if (!Objects.equals(favorite.getUserId(), SecurityUtils.currentUserId())) {
            throw new BizException(ResultCode.FORBIDDEN);
        }
        return favorite;
    }

    private ChatSession requireOwnSession(Long sessionId, Long userId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw new BizException(ResultCode.NOT_FOUND, "会话不存在");
        }
        LoginUser user = SecurityUtils.currentUser();
        if (!user.isAdmin() && !Objects.equals(session.getUserId(), userId)) {
            throw new BizException(ResultCode.FORBIDDEN);
        }
        return session;
    }

    /** 取该回答对应的问题（同会话中 id 更小的最后一条 user 消息） */
    private String latestQuestion(Long sessionId, Long beforeMessageId) {
        List<ChatMessage> questions = messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId)
                .eq(ChatMessage::getRole, "user")
                .lt(ChatMessage::getId, beforeMessageId)
                .orderByDesc(ChatMessage::getId)
                .last("LIMIT 1"));
        return questions.isEmpty() ? null : questions.get(0).getContent();
    }

    /** 默认收藏夹：懒创建，注册新户主时也复用，保证体验一致 */
    public void ensureDefaultFolder(Long userId) {
        Long count = folderMapper.selectCount(Wrappers.<FavoriteFolder>lambdaQuery()
                .eq(FavoriteFolder::getUserId, userId));
        if (count != null && count > 0) {
            return;
        }
        FavoriteFolder folder = new FavoriteFolder();
        folder.setUserId(userId);
        folder.setName(DEFAULT_FOLDER);
        folder.setSortNo(0);
        folder.setIsDefault(1);
        folderMapper.insert(folder);
    }

    private static long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return value == null ? 0L : Long.parseLong(value.toString());
    }

    private static String truncate(String text, int max) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        String flat = text.trim();
        return flat.length() <= max ? flat : flat.substring(0, max) + "…";
    }
}
