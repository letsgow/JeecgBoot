package org.jeecg.modules.airag.textbook.session.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serializable;
import java.util.Date;

/**
 * 教材 AI 会话消息。
 *
 * <p>每轮固定两条：用户提问与助手回答。工具调用轨迹等信息放在 {@code metadataJson}，
 * 这样「轮次」始终等于消息序号的一半，按轮截取上下文时不会因为工具消息而错位。</p>
 */
@Data
@TableName("airag_textbook_message")
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = false)
@Schema(description = "教材AI会话消息")
public class AiragTextbookMessage implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.ASSIGN_ID)
    @Schema(description = "消息ID")
    private String id;

    @Schema(description = "所属会话ID")
    private String sessionId;

    @Schema(description = "轮次ID，同一轮的提问与回答共用一个")
    private String turnId;

    @Schema(description = "会话内轮次序号，从1开始")
    private Integer turnIndex;

    @Schema(description = "会话内消息序号：用户为2n-1，助手为2n")
    private Integer seq;

    @Schema(description = "角色：user / assistant")
    private String role;

    @Schema(description = "消息正文")
    private String content;

    @Schema(description = "状态：completed / failed")
    private String status;

    @Schema(description = "意图、工具调用轨迹与错误信息")
    private String metadataJson;

    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "创建时间")
    private Date createTime;

    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "更新时间")
    private Date updateTime;
}
