/**
 * 运行详情里**位于 `result` 之外**的图字段清单（单一真值来源）。
 *
 * <p>两处必须逐字一致，此前的两份手抄就是漂移点：</p>
 * <ul>
 *   <li>{@code useAgentRunSession} 在终态把详情顶层的这些字段并回结果对象
 *       （`publishDetailPayload`），页面因此能在轮询结果上直接读到它们；</li>
 *   <li>{@code AgentRunHistory} 在恢复历史行时做同一件事（`withGraphFields`），
 *       让"历史恢复的结果"与"轮询出来的结果"形状相同。</li>
 * </ul>
 *
 * <p>刻意保持为冻结的纯数据，且不含业务函数：它同时被 composable 与展示组件引用，
 * 不应把任何会话状态带进来。</p>
 */
export const DETAIL_RUN_KEYS = Object.freeze([
  'graphId',
  'delivery',
  'orchestration',
  'trajectory',
])
