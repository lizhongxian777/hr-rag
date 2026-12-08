package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.ChatSession;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 会话 Mapper。
 */
public interface ChatSessionMapper extends BaseMapper<ChatSession> {

    /** 消息落库后同步会话统计，避免每次列表查询都 count(*) */
    @Update("""
            UPDATE chat_session
            SET message_count = message_count + #{delta},
                last_time = NOW()
            WHERE id = #{sessionId}
            """)
    int increaseMessageCount(@Param("sessionId") Long sessionId, @Param("delta") int delta);
}
