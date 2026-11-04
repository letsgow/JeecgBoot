package org.jeecg.modules.airag.textbook.session.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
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
 * 教材 AI 会话。
 *
 * <p>主键由业务侧自定义传入，服务端只在未传时生成，因此使用 {@link IdType#INPUT}：
 * 不会出现「客户端给了 ID、框架又生成一个」的分歧。</p>
 */
@Data
@TableName("airag_textbook_session")
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = false)
@Schema(description = "教材AI会话")
public class AiragTextbookSession implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.INPUT)
    @Schema(description = "会话ID，业务侧自定义或服务端生成")
    private String id;

    @Schema(description = "业务侧用户标识，用于会话归属校验")
    private String userId;

    @Schema(description = "教材Agent应用ID")
    private String appId;

    @Schema(description = "教材知识库ID")
    private String knowledgeId;

    @Schema(description = "会话标题")
    private String title;

    @Schema(description = "已开启的轮次数量，含失败轮次")
    private Integer turnCount;

    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "最后活跃时间")
    private Date lastActiveTime;

    @Schema(description = "会话状态：active / archived")
    private String status;

    /** 正在回答的轮次 ID；为空表示没有进行中的轮次。 */
    @Schema(description = "正在回答的轮次ID")
    private String activeTurnId;

    /** 进行中轮次的截止时间，由数据库时间计算；超时轮次在下一次访问时按失败收尾。 */
    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss.SSS")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss.SSS")
    @Schema(description = "进行中轮次的截止时间")
    private Date activeUntil;

    /**
     * 上下文快照版本。
     *
     * <p>每次轮次收尾、超时收尾或删除都会 +1，Redis 里的历史快照 key 带这个版本号：
     * 数据库提交后即使缓存写失败，也只是缺少新版本的缓存，永远不会读到旧版本的历史。</p>
     */
    @Schema(description = "上下文快照版本")
    private Integer contextVersion;

    /** 逻辑删除：0 正常，1 已删除。加了 @TableLogic 后查询会自动排除已删除会话。 */
    @TableLogic
    @Schema(description = "删除标记：0正常 1已删除")
    private Integer delFlag;

    @Schema(description = "创建人")
    private String createBy;

    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "创建时间")
    private Date createTime;

    @Schema(description = "更新人")
    private String updateBy;

    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "更新时间")
    private Date updateTime;
}
