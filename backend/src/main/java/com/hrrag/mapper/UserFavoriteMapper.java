package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.UserFavorite;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 用户收藏 Mapper。
 *
 * <p>唯一键 {@code (user_id, target_type, target_id)} 是"收藏幂等"的最后一道保险：
 * 即便前端连点两次，第二次插入也会被数据库挡住，不会出现重复收藏。</p>
 */
@Mapper
public interface UserFavoriteMapper extends BaseMapper<UserFavorite> {

    /** 每个收藏夹的条目数（一次性查回，避免 N+1） */
    @Select("""
            SELECT folder_id AS folderId, COUNT(*) AS total
            FROM user_favorite
            WHERE user_id = #{userId}
            GROUP BY folder_id
            """)
    List<Map<String, Object>> countByFolder(@Param("userId") Long userId);

    /** 某组目标里我收藏了哪些（大厅列表标记"已收藏"用） */
    @Select("""
            <script>
            SELECT target_id FROM user_favorite
            WHERE user_id = #{userId} AND target_type = #{targetType}
              AND target_id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> selectFavedTargetIds(@Param("userId") Long userId,
                                    @Param("targetType") String targetType,
                                    @Param("ids") List<Long> ids);
}
