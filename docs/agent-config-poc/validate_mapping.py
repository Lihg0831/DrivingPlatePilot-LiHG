#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Agent Config 映射可行性验证（只读项目 YAML，产物写入 docs/agent-config-poc/）。

验证方法：把官方 spring-ai-alibaba-starter-config-nacos 的配置矩阵
（AgentVO / PromptVO / ModelVO / McpServersVO / PartnerAgentsVO / MemoryVO）
与本项目 agent-graphs.yml 的强类型合同 AgentGraphDefinition 逐字段对照，
统计「可直接映射 / 需适配 / 不可映射」，并生成一张专家卡的 Nacos POC 样例。

不依赖第三方库；不修改任何生产代码。
"""
from __future__ import annotations

import json
import re
from dataclasses import dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
YAML = ROOT / "springboot/src/main/resources/agent-graphs.yml"
OUT = ROOT / "docs/agent-config-poc"
EXAMPLE = OUT / "nacos-example"

# 官方 Agent Config 配置矩阵（来源：starter-config-nacos 的 VO 类与 NacosReactAgentBuilder.build()）
OFFICIAL_FIELDS = {
    "agent-base.json / AgentVO": ["name", "description", "promptKey", "maxIterations"],
    "prompt-{key}.json / PromptVO": ["template", "variables", "version"],
    "model.json / ModelVO": ["model", "apiKey", "baseUrl", "temperature", "maxTokens"],
    "mcp-servers.json / McpServersVO": ["servers", "tool whitelist"],
    "partner-agents.json / PartnerAgentsVO": ["A2A partner agents"],
    "memory / MemoryVO": ["saver config"],
}

# 项目字段 -> (判定, 官方落点, 说明)
VERDICT = {
    "graphId": ("NO", "-", "业务路由元数据；官方是单 agentName，无多图注册概念"),
    "roleCode": ("NO", "-", "角色权限元数据，需 Java 侧按登录身份路由到图"),
    "agentType": ("NO", "-", "运行记录类型，需 Java 侧轨迹服务"),
    "supervisor.name": ("ADAPT", "agent-base.json / name", "可作为 agentName，但 supervisor 还需路由输出契约"),
    "supervisor.system_prompt": ("YES", "prompt-{key}.json / template", "文本可直接搬，支持版本与热更新"),
    "supervisor.instruction": ("ADAPT", "prompt-{key}.json / template", "需与 system_prompt 合并为单模板"),
    "supervisor.allowed_targets": ("NO", "-", "图条件边白名单，配置层无对应（属拓扑）"),
    "expert.name": ("YES", "agent-base.json / name", "每个专家一个 agentName"),
    "expert.description": ("YES", "agent-base.json / description", "直接对应"),
    "expert.system_prompt": ("YES", "prompt-{key}.json / template", "直接对应，最大收益项"),
    "expert.output_key": ("ADAPT", "ReactAgent.outputKey", "builder 有该能力，但 AgentVO 未暴露，需 Java 侧补齐"),
    "expert.tools": ("ADAPT", "mcp-servers.json / 工具白名单 + localTools", "可用白名单；但本地 Java 工具内部读 SecurityUser，MCP 化会破坏数据边界，建议保留 localTools"),
    "expert.is_final_author": ("NO", "-", "图终局标记，属拓扑/装配，配置层无对应"),
    "guardrails.maxRounds": ("ADAPT", "agent-base.json / maxIterations", "单 agent 迭代上限，可近似，语义不等价"),
    "guardrails.maxLlmCalls": ("NO", "-", "整图 LLM 调用预算，官方无对应"),
    "guardrails.maxTotalTokens": ("ADAPT", "model.json / maxTokens", "单次输出上限 ≠ 整图 token 预算"),
    "guardrails.finalAuthorReserveMillis": ("NO", "-", "项目自研 deadline 预算，官方无对应"),
    "graph topology": ("NO", "-", "START→supervisor→条件边→专家→回边→FINISH→finalize 需 StateGraph 表达"),
    "data scope (SecurityUser)": ("NO", "-", "按登录身份限定工具数据范围，必须 Java 侧注入 RunnableConfig/metadata"),
    "trajectory / degraded": ("NO", "-", "轨迹落库与降级出口，项目自研，官方仅 Observation 部分覆盖"),
    "narrative verifier": ("NO", "-", "2016 行事实核验规则，官方 Admin 评估器可部分替代但需重写规则"),
}


@dataclass
class Card:
    graph: str
    kind: str  # supervisor | expert
    name: str
    description: str = ""
    prompt: str = ""
    instruction: str = ""
    allowed_targets: list[str] = field(default_factory=list)
    output_key: str = ""
    tools: list[str] = field(default_factory=list)
    final_author: bool = False


def parse(path: Path) -> tuple[list[dict], list[Card]]:
    graphs: list[dict] = []
    cards: list[Card] = []
    cur_graph: dict | None = None
    cur_card: Card | None = None
    section = ""       # supervisor | experts | guardrails | ""
    collecting = ""    # system_prompt 收集状态："" | "sup" | "exp"
    prompt_buf: list[str] = []

    def flush_prompt():
        nonlocal collecting, prompt_buf
        if collecting and cur_card is not None:
            cur_card.prompt = "\n".join(prompt_buf).strip()
        collecting, prompt_buf = "", []

    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.rstrip()
        stripped = line.strip()
        indent = len(line) - len(line.lstrip(" "))

        if collecting:
            # 块内容：缩进更深、或空行；遇到同级键则结束
            if not stripped or (indent >= 8 and not re.match(r"^(name|description|system_prompt|instruction|allowed_targets|output_key|tools|is_final_author|graphId|roleCode|agentType|guardrails|supervisor|experts):", stripped)):
                if stripped and not stripped.startswith("#"):
                    prompt_buf.append(stripped)
                continue
            flush_prompt()

        if not stripped or stripped.startswith("#"):
            continue

        m = re.match(r"^  - graphId:\s*(\S+)", line)
        if m:
            flush_prompt()
            cur_graph = {"graphId": m.group(1), "experts": 0, "guardrails": {}}
            graphs.append(cur_graph)
            cur_card, section = None, ""
            continue

        m = re.match(r"^    (roleCode|agentType):\s*(.+)$", line)
        if m and cur_graph:
            cur_graph[m.group(1)] = m.group(2).strip()
            continue

        if re.match(r"^    supervisor:", line):
            flush_prompt()
            section = "supervisor"
            cur_card = Card(cur_graph["graphId"], "supervisor", "")
            cards.append(cur_card)
            continue
        if re.match(r"^    experts:", line):
            flush_prompt()
            section, cur_card = "experts", None
            continue
        if re.match(r"^    guardrails:", line):
            flush_prompt()
            section, cur_card = "guardrails", None
            continue

        m = re.match(r"^      - name:\s*(.+)$", line)
        if m and section == "experts":
            flush_prompt()
            cur_card = Card(cur_graph["graphId"], "expert", m.group(1).strip())
            cards.append(cur_card)
            cur_graph["experts"] += 1
            continue

        m = re.match(r"^\s*(name|description|instruction|output_key):\s*(.+)$", line)
        if m and cur_card is not None:
            key, val = m.group(1), m.group(2).strip()
            setattr(cur_card, key, val)
            continue

        if re.match(r"^\s*system_prompt:\s*\|", line):
            collecting = "sup" if cur_card.kind == "supervisor" else "exp"
            prompt_buf = []
            continue

        m = re.match(r"^\s*allowed_targets:\s*\[(.*)\]", line)
        if m and cur_card is not None:
            cur_card.allowed_targets = [x.strip() for x in m.group(1).split(",") if x.strip()]
            continue

        m = re.match(r"^\s*tools:\s*\[(.*)\]", line)
        if m and cur_card is not None:
            cur_card.tools = [x.strip() for x in m.group(1).split(",") if x.strip()]
            continue

        m = re.match(r"^\s*is_final_author:\s*(true|false)", line)
        if m and cur_card is not None:
            cur_card.final_author = m.group(1) == "true"
            continue

        m = re.match(r"^\s*(maxRounds|maxLlmCalls|maxTotalTokens|finalAuthorReserveMillis):\s*(\d+)", line)
        if m and cur_graph is not None:
            cur_graph["guardrails"][m.group(1)] = int(m.group(2))
            continue

    flush_prompt()
    return graphs, cards


def main() -> None:
    graphs, cards = parse(YAML)
    OUT.mkdir(parents=True, exist_ok=True)
    EXAMPLE.mkdir(parents=True, exist_ok=True)

    experts = [c for c in cards if c.kind == "expert"]
    sups = [c for c in cards if c.kind == "supervisor"]
    authors = [c for c in experts if c.final_author]
    total_prompt_chars = sum(len(c.prompt) for c in cards)
    dup_prefix_hint = sum(1 for c in cards if "严禁" in c.prompt and "编造" in c.prompt)

    counts = {}
    for v in VERDICT.values():
        counts[v[0]] = counts.get(v[0], 0) + 1

    # ---- 逐卡字段完整性检查 ----
    issues = []
    for c in cards:
        if not c.name:
            issues.append(f"{c.graph}/{c.kind}: 缺 name")
        if not c.prompt:
            issues.append(f"{c.graph}/{c.name}: system_prompt 为空")
        if c.kind == "expert":
            if not c.output_key:
                issues.append(f"{c.graph}/{c.name}: 缺 output_key")
            if not c.description:
                issues.append(f"{c.graph}/{c.name}: 缺 description")
        else:
            if not c.allowed_targets:
                issues.append(f"{c.graph}/{c.name}: 缺 allowed_targets")

    # ---- 生成 POC 样例：coach 图的 coach_roster_expert ----
    sample = next((c for c in experts if c.name == "coach_roster_expert"), experts[0])
    key = sample.name.replace("_", "-")
    (EXAMPLE / "agent-base.json").write_text(json.dumps({
        "name": sample.name,
        "description": sample.description,
        "promptKey": f"{key}-v1",
        "maxIterations": 4,
        "_comment": "POC 样例：一个专家 = 一个 ReactAgent 配置；19 张专家卡需 19 组配置",
    }, ensure_ascii=False, indent=2), encoding="utf-8")
    (EXAMPLE / f"prompt-{key}-v1.json").write_text(json.dumps({
        "template": sample.prompt,
        "variables": [],
        "version": 1,
        "_comment": "原文逐字迁移；variables 用于身份/时间等运行时变量",
    }, ensure_ascii=False, indent=2), encoding="utf-8")
    (EXAMPLE / "model.json").write_text(json.dumps({
        "model": "qwen-plus",
        "baseUrl": "https://dashscope.aliyuncs.com/compatible-mode/v1",
        "apiKey": "${DASHSCOPE_API_KEY}",
        "temperature": 0.2,
        "maxTokens": 2048,
        "_comment": "验证点：ModelVO 支持 baseUrl+apiKey，即『给 URL+Key』配置化且可热更新",
    }, ensure_ascii=False, indent=2), encoding="utf-8")
    (EXAMPLE / "mcp-servers.json").write_text(json.dumps({
        "toolWhitelist": sample.tools,
        "_comment": "POC 建议保留 localTools（Java 工具内部读 SecurityUser）；白名单仅做校验，不 MCP 化",
    }, ensure_ascii=False, indent=2), encoding="utf-8")
    (EXAMPLE / "topology-skeleton.yml").write_text(
        "# 必须留在 Java / StateGraph 的部分（Agent Config 无法表达）\n"
        f"graphId: {sample.graph}\n"
        "roleCode: COACH\n"
        "agentType: COACH_TEACHING\n"
        "supervisor:\n"
        "  allowed_targets: [coach_roster_expert, theory_weakness_expert, readiness_expert, coach_knowledge_expert, teaching_plan_author, FINISH]\n"
        "experts:\n"
        + "".join(f"  - name: {c.name}\n    output_key: {c.output_key}\n    is_final_author: {str(c.final_author).lower()}\n"
                  for c in experts if c.graph == sample.graph)
        + "guardrails: { maxRounds: 16, maxLlmCalls: 45, maxTotalTokens: 60000, finalAuthorReserveMillis: 30000 }\n"
          "dataScope: AgentScopeResolver(SecurityUser)   # 进程内身份边界，禁止跨服务\n"
          "trajectory: AgentTrajectoryRecorder           # 落库 + 降级出口\n"
          "verifier: RoleAgentNarrativeVerifier          # 事实一致性门禁\n",
        encoding="utf-8")

    # ---- 验证结果 ----
    lines = [
        "# Agent Config 映射可行性验证结果（脚本自动生成）",
        "",
        f"- 数据来源：`{YAML.relative_to(ROOT)}`（脚本只读）",
        f"- 图数量：**{len(graphs)}**；专家卡：**{len(experts)}**；supervisor 卡：**{len(sups)}**；提示词块合计：**{len(cards)}**",
        f"- 最终作者卡：**{len(authors)}**（每图 1 张）",
        f"- 全部 system_prompt 字符数：**{total_prompt_chars:,}**；含「严禁/编造」类重复禁令的卡：**{dup_prefix_hint}** 张",
        f"- 字段完整性问题：**{len(issues)}** 处" + ("" if not issues else "：" + "; ".join(issues)),
        "",
        "## 逐字段映射判定",
        "",
        "| 项目字段 | 判定 | 官方落点 | 说明 |",
        "| --- | --- | --- | --- |",
    ]
    label = {"YES": "✅ 可直接映射", "ADAPT": "⚠️ 需适配", "NO": "❌ 不可映射"}
    for k, (v, target, note) in VERDICT.items():
        lines.append(f"| `{k}` | {label[v]} | {target} | {note} |")
    lines += [
        "",
        f"**统计**：可直接映射 {counts.get('YES', 0)} 项 / 需适配 {counts.get('ADAPT', 0)} 项 / 不可映射 {counts.get('NO', 0)} 项（共 {len(VERDICT)} 项）。",
        "",
        "## 每图专家卡清单",
        "",
    ]
    for g in graphs:
        lines.append(f"- `{g['graphId']}`（{g.get('roleCode','?')}）：{g['experts']} 张专家卡 + 1 张 supervisor；护栏 {g['guardrails']}")
    lines += [
        "",
        "## 生成的 POC 样例",
        "",
        f"`nacos-example/` 以 `{sample.name}` 为例生成 5 个文件：4 个 Nacos 配置 + 1 个 topology-skeleton.yml（Java 侧必须保留的部分）。",
        "",
        "## 结论",
        "",
        "**部分可行，不能整体替换**：文本性内容（name/description/system_prompt/模型参数/工具白名单）可映射到官方 Agent Config，",
        "但图拓扑、按登录身份的数据边界、整图护栏预算、轨迹/降级/事实验证器均无法表达，必须保留 Java 侧。",
        "建议采用「瘦骨架 + Nacos Prompt」混合方案，先用单专家卡跑 POC（详见主报告）。",
    ]
    (OUT / "mapping-validation-result.md").write_text("\n".join(lines) + "\n", encoding="utf-8")

    print(f"graphs={len(graphs)} experts={len(experts)} supervisors={len(sups)} authors={len(authors)}")
    print(f"prompt_chars={total_prompt_chars} duplicate_ban_cards={dup_prefix_hint} issues={len(issues)}")
    print(f"verdict: YES={counts.get('YES',0)} ADAPT={counts.get('ADAPT',0)} NO={counts.get('NO',0)}")
    print(f"output: {OUT / 'mapping-validation-result.md'}")
    print(f"example: {EXAMPLE}")


if __name__ == "__main__":
    main()
