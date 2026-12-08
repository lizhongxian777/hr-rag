package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.HallLike;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 大厅点赞 Mapper。
 */
@Mapper
public interface HallLikeMapper extends BaseMapper<HallLike> {

    /** 列表页批量标记"我赞过哪些"，避免逐条查询 */
    @Select("""
            <script>
            SELECT post_id FROM hall_like
            WHERE user_id = #{userId}
              AND post_id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> selectLikedPostIds(@Param("userId") Long userId, @Param("ids") List<Long> ids);
}
