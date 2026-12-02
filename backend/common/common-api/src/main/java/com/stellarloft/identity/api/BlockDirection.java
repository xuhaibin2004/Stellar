package com.stellarloft.identity.api;

/**
 * 双向屏蔽关系方向（纯契约枚举，零框架依赖）。
 *
 * <p>命名以「actor 视角」为准：
 * <ul>
 *   <li>{@link #BLOCKED_BY_TARGET}：目标用户拉黑了 actor；</li>
 *   <li>{@link #BLOCKED_BY_ACTOR}：actor 拉黑了目标用户；</li>
 *   <li>{@link #MUTUAL}：双方互相拉黑。</li>
 * </ul>
 */
public enum BlockDirection {
    NONE,
    BLOCKED_BY_TARGET,
    BLOCKED_BY_ACTOR,
    MUTUAL
}
