package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.entity.BizQuestion;

import java.util.List;

/**
 * Runtime source of driving questions used to build the knowledge index.
 */
public interface QuestionKnowledgeSource {

    List<BizQuestion> findAll(Integer subject);
}
