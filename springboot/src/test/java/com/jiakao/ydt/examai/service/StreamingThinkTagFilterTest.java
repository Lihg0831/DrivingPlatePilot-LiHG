package com.jiakao.ydt.examai.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StreamingThinkTagFilterTest {

    @Test
    void passesThroughPlainTextUnchanged() {
        StreamingThinkTagFilter filter = new StreamingThinkTagFilter();

        StringBuilder out = new StringBuilder();
        out.append(filter.accept("第一段内容，"));
        out.append(filter.accept("第二段内容。"));
        out.append(filter.flush());

        assertThat(out.toString()).isEqualTo("第一段内容，第二段内容。");
    }

    @Test
    void stripsThinkBlockSplitAcrossChunkBoundaries() {
        StreamingThinkTagFilter filter = new StreamingThinkTagFilter();

        StringBuilder out = new StringBuilder();
        out.append(filter.accept("<thi"));
        out.append(filter.accept("nk>内部推理过程</th"));
        out.append(filter.accept("ink>正文内容"));
        out.append(filter.flush());

        assertThat(out.toString()).isEqualTo("正文内容");
    }

    @Test
    void stripsThinkBlockWhenStreamedOneCharacterAtATime() {
        StreamingThinkTagFilter filter = new StreamingThinkTagFilter();
        String input = "前缀<think>隐藏的思维链 1 < 2 </thx> 继续</think>后缀";

        StringBuilder out = new StringBuilder();
        for (int i = 0; i < input.length(); i++) {
            out.append(filter.accept(String.valueOf(input.charAt(i))));
        }
        out.append(filter.flush());

        assertThat(out.toString()).isEqualTo("前缀后缀");
    }

    @Test
    void preservesFalseStartAngleBracketsOutsideThinkAndStripsRealThinkBlock() {
        StreamingThinkTagFilter filter = new StreamingThinkTagFilter();

        StringBuilder out = new StringBuilder();
        out.append(filter.accept("车速 < 60 公里，且 <th"));
        out.append(filter.accept("x>非标签，接着 <th"));
        out.append(filter.accept("<think>思考</think>结论"));
        out.append(filter.flush());

        assertThat(out.toString()).isEqualTo("车速 < 60 公里，且 <thx>非标签，接着 <th结论");
    }

    @Test
    void discardsUnclosedThinkBlockAtEndOfStreamAndFlushesLiteralTrailingPrefix() {
        StreamingThinkTagFilter unclosed = new StreamingThinkTagFilter();
        String r1 = unclosed.accept("开头<think>未闭合的思考内容") + unclosed.flush();
        assertThat(r1).isEqualTo("开头");

        StreamingThinkTagFilter trailingLiteral = new StreamingThinkTagFilter();
        String r2 = trailingLiteral.accept("保留<th") + trailingLiteral.flush();
        assertThat(r2).isEqualTo("保留<th");
    }

    @Test
    void handlesCaseInsensitiveAndMultipleThinkBlocksAndStripAll() {
        String raw = "<THINK>a</THINK>**错因纠偏**<think>b</think>正文";
        assertThat(StreamingThinkTagFilter.stripAll(raw)).isEqualTo("**错因纠偏**正文");
    }
}
