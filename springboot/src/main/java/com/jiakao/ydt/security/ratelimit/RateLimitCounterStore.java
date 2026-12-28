package com.jiakao.ydt.security.ratelimit;

import java.time.Duration;

/**
 * 公共接口限流计数器存储 SPI（包 1 默认有界内存实现，包 6 可无缝替换为 Redis Lua 实现）。
 */
public interface RateLimitCounterStore {

    /**
     * 在指定窗口内尝试申请 1 次配额。
     *
     * @param key         限流维度键
     * @param maxRequests 窗口内最大允许次数（{@code <= 0} 视为不限流）
     * @param window      统计窗口时长
     * @return true 表示放行，false 表示已达上限
     */
    boolean tryAcquire(String key, int maxRequests, Duration window);
}
