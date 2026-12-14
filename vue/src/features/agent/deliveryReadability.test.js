import { describe, expect, it } from 'vitest'

import { formatDeliveryForReadability, prettifyDisplayNumbers } from './deliveryReadability'
import { renderSafeMarkdown } from './safeMarkdown'

describe('deliveryReadability 报告可读性增强', () => {
  it('turns dense semicolon-separated multi-student sections into scannable bullet lists with clean numbers', () => {
    const denseCoachReport = [
      '## 本期教学重点',
      '',
      '刘宇航：学习阶段1，最新模拟分30分，最新考试状态已批准，理论练习科目1通过率0.000000%，错题数7道；伍颖：学习阶段2，最新模拟分91分，最新考试状态已完成，理论练习科目1通过率40.000000%，错题数46道；余佳：学习阶段5，最新模拟分84分，最新考试状态已批准，理论练习科目1通过率25.000000%，错题数50道，科目4通过率33.333333%，错题数34道；陈杰：学习阶段2，最新模拟分99分，最新考试状态已完成，理论练习科目1通过率100.000000%，错题数2道；滕恒燕：学习阶段2，最新模拟分87分，最新考试状态已批准，理论练习科目1通过率20.000000%，错题数52道。',
      '',
      '## 按优先级排序的学员分组建议',
      '',
      '第一优先级：刘宇航（学习阶段1，最新模拟分30分，理论练习科目1通过率0.000000%）；第二优先级：滕恒燕（学习阶段2，理论练习科目1错题数52道，通过率20.000000%）；第三优先级：余佳（学习阶段5，理论练习科目1错题数50道，通过率25.000000%；科目4错题数34道，通过率33.333333%）；第四优先级：伍颖（学习阶段2，理论练习科目1错题数46道，通过率40.000000%）；第五优先级：陈杰（学习阶段2，理论练习科目1错题数2道，通过率100.000000%）。',
      '',
      '## 每个重点对应的训练动作',
      '',
      '针对刘宇航：安排练习科目1基础题型，复核其最新模拟分30分与理论练习平均分30.0000是否一致；针对滕恒燕：复练科目1错题本全部52道题目，比对最新模拟分87分与错题分布关联性。',
      '',
      '## 复习节奏',
      '',
      '刘宇航：需人工复核其理论练习科目1平均分30.0000与最新模拟分30是否持续一致；伍颖：观察其科目1最新模拟分91分与理论练习平均分85.6000的差距；陈杰：确认其科目1理论练习最新分99与平均分96.0000的稳定性；滕恒燕：比对其科目1理论练习最新分87与平均分86.4000的波动情况。',
    ].join('\n')

    const formatted = formatDeliveryForReadability(denseCoachReport)

    // 1. 保留原有章节结构
    expect(formatted).toContain('## 本期教学重点')
    expect(formatted).toContain('## 按优先级排序的学员分组建议')
    expect(formatted).toContain('## 每个重点对应的训练动作')
    expect(formatted).toContain('## 复习节奏')

    // 2. 拆分为逐条列表并高亮前导主语
    expect(formatted).toContain('- **刘宇航**：学习阶段1，最新模拟分30分')
    expect(formatted).toContain('- **伍颖**：学习阶段2，最新模拟分91分')
    expect(formatted).toContain('- **余佳**：学习阶段5，最新模拟分84分')
    expect(formatted).toContain('- **第一优先级**：刘宇航（学习阶段1，最新模拟分30分，理论练习科目1通过率0%）')
    expect(formatted).toContain('- **针对刘宇航**：安排练习科目1基础题型')

    // 3. 括号内的分号不被误拆（余佳科目1与科目4仍在同一条目里）
    expect(formatted).toContain(
      '- **第三优先级**：余佳（学习阶段5，理论练习科目1错题数50道，通过率25%；科目4错题数34道，通过率33.3%）',
    )

    // 4. 冗长数据库小数被整理为易读数值
    expect(formatted).not.toContain('0.000000%')
    expect(formatted).not.toContain('40.000000%')
    expect(formatted).not.toContain('33.333333%')
    expect(formatted).not.toContain('85.6000')
    expect(formatted).not.toContain('30.0000')
    expect(formatted).toContain('通过率0%')
    expect(formatted).toContain('通过率40%')
    expect(formatted).toContain('通过率33.3%')
    expect(formatted).toContain('通过率100%')
    expect(formatted).toContain('平均分85.6')
    expect(formatted).toContain('平均分96')
    expect(formatted).toContain('平均分86.4')

    // 5. 经由 safeMarkdown 渲染后产出清晰的 ul > li 结构
    const html = renderSafeMarkdown(formatted)
    expect(html).toContain('<ul><li><strong>刘宇航</strong>')
    expect(html).toContain('<li><strong>第三优先级</strong>：余佳（')
  })

  it('keeps short natural sentences, normal decimals, dates, and code fences untouched', () => {
    const source = [
      '## 概览',
      '',
      '成绩稳步上升；继续保持。',
      '',
      '平均分 84.67 分，通过率 43.75%，统计日期 2026-12-14。',
      '',
      '```',
      '刘宇航：0.000000%；伍颖：40.000000%',
      '```',
      '',
      '行内代码示例：`avg=85.6000` 保持原样。',
    ].join('\n')

    const formatted = formatDeliveryForReadability(source)

    expect(formatted).toContain('成绩稳步上升；继续保持。')
    expect(formatted).not.toContain('- 成绩稳步上升')
    expect(formatted).toContain('84.67')
    expect(formatted).toContain('43.75%')
    expect(formatted).toContain('2026-12-14')
    expect(formatted).toContain('刘宇航：0.000000%；伍颖：40.000000%')
    expect(formatted).toContain('`avg=85.6000`')
  })

  it('bolds plain Chinese lead labels on existing list items without touching URLs or bold text', () => {
    const source = [
      '- 刘宇航：需要优先复练科目一错题。',
      '- **伍颖**：已有粗体保持原样。',
      '- 访问 https://example.com/help 查看说明。',
    ].join('\n')

    const formatted = formatDeliveryForReadability(source)

    expect(formatted).toContain('- **刘宇航**：需要优先复练科目一错题。')
    expect(formatted).toContain('- **伍颖**：已有粗体保持原样。')
    expect(formatted).toContain('- 访问 https://example.com/help 查看说明。')
  })

  it('prettifyDisplayNumbers cleans 4+ decimal precision noise without altering 1-3 decimals or versions', () => {
    expect(prettifyDisplayNumbers('通过率0.000000%，平均分85.6000，占比33.333333%')).toBe(
      '通过率0%，平均分85.6，占比33.3%',
    )
    expect(prettifyDisplayNumbers('版本 1.1.2.4 与 84.67 分和 4.85 星')).toBe(
      '版本 1.1.2.4 与 84.67 分和 4.85 星',
    )
  })
})
