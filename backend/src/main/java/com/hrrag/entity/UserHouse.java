package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 我的房屋（user_house）：业主登记的房屋参数档案。
 *
 * <p>分两类登记：<b>BUILT</b>（已建成/正在装修的房屋）与 <b>EXPECTED</b>（计划购买/期望的房屋）。
 * 问答时可将房屋上下文注入 RAG 提示词，让回答从"通用国标条文"变成"针对我家情况的建议"。</p>
 */
@Data
@TableName("user_house")
public class UserHouse {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 房屋类型：BUILT 已建成 / EXPECTED 期望房屋 */
    private String houseType;

    /** 小区或城市，如"杭州市拱墅区" */
    private String location;

    /** 建筑面积（㎡） */
    private BigDecimal area;

    /** 户型，如"三室两厅两卫" */
    private String layout;

    /** 楼层情况，如"18层高层的15层" */
    private String floorInfo;

    /** 装修预算（万元），用于建议时控制材料档次描述 */
    private BigDecimal budgetWan;

    /** 装修风格或其他备注，如"现代简约，家有老人小孩" */
    private String notes;

    /** 是否作为问答默认上下文：一个用户最多一条 BUILT / EXPECTED 各为 default */
    private Integer isDefault;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
