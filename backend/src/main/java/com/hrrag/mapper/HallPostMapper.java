package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hrrag.entity.HallPost;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 大厅问答 Mapper。
 *
 * <p>"热门"排序放在 SQL 里算，而不是查出来再排：热度需要参与分页，
 * 若在内存里排就只能全表取回。排序公式为
 * {@code (赞×3 + 收藏×2 + 浏览×0.1) / (发布天数+2)^0.3}，
 * 分母做时间衰减 —— 老问答不会因为早期积累的赞永远霸榜，新问答有机会冒头。</p>
 */
@Mapper
public interface HallPostMapper extends BaseMapper<HallPost> {

    /** 大厅列表（热度排序，时间衰减） */
    @Select("""
            <script>
            SELECT * FROM hall_post
            WHERE status = 'PUBLISHED'
            <if test="category != null and category != ''"> AND category = #{category}</if>
            <if test="keyword != null and keyword != ''">
                AND (question LIKE CONCAT('%', #{keyword}, '%') OR tags LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            ORDER BY featured DESC,
                     (like_count * 3 + fav_count * 2 + view_count * 0.1)
                         / POW(DATEDIFF(NOW(), create_time) + 2, 0.3) DESC,
                     create_time DESC
            </script>
            """)
    Page<HallPost> selectHot(Page<HallPost> page,
                             @Param("category") String category,
                             @Param("keyword") String keyword);

    /** 大厅列表（最新排序，精选仍置顶） */
    @Select("""
            <script>
            SELECT * FROM hall_post
            WHERE status = 'PUBLISHED'
            <if test="category != null and category != ''"> AND category = #{category}</if>
            <if test="keyword != null and keyword != ''">
                AND (question LIKE CONCAT('%', #{keyword}, '%') OR tags LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            ORDER BY featured DESC, create_time DESC
            </script>
            """)
    Page<HallPost> selectLatest(Page<HallPost> page,
                                @Param("category") String category,
                                @Param("keyword") String keyword);

    /** 我公开过的问答（含审核中/被驳回，便于用户自己看状态） */
    @Select("""
            SELECT * FROM hall_post
            WHERE user_id = #{userId}
            ORDER BY create_time DESC
            """)
    Page<HallPost> selectMine(Page<HallPost> page, @Param("userId") Long userId);

    /** 后台待审列表 */
    @Select("""
            <script>
            SELECT * FROM hall_post
            WHERE status = #{status}
            <if test="keyword != null and keyword != ''">
                AND question LIKE CONCAT('%', #{keyword}, '%')
            </if>
            ORDER BY create_time ASC
            </script>
            """)
    Page<HallPost> selectByStatus(Page<HallPost> page,
                                  @Param("status") String status,
                                  @Param("keyword") String keyword);

    /** 浏览数自增（只在详情页调用一次，用 SQL 自增避免并发覆盖） */
    @Update("UPDATE hall_post SET view_count = view_count + 1 WHERE id = #{id}")
    int increaseView(@Param("id") Long id);

    /** 点赞数增减（允许为 0 时不为负） */
    @Update("UPDATE hall_post SET like_count = GREATEST(like_count + #{delta}, 0) WHERE id = #{id}")
    int changeLike(@Param("id") Long id, @Param("delta") int delta);

    /** 被收藏数增减 */
    @Update("UPDATE hall_post SET fav_count = GREATEST(fav_count + #{delta}, 0) WHERE id = #{id}")
    int changeFav(@Param("id") Long id, @Param("delta") int delta);
}
