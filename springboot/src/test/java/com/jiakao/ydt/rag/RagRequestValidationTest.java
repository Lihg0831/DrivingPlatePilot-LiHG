package com.jiakao.ydt.rag;

import com.jiakao.ydt.rag.dto.RagSearchRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RagRequestValidationTest {

    private static jakarta.validation.ValidatorFactory validatorFactory;
    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        validatorFactory.close();
    }

    @Test
    void blankSearchQueryHasBusinessMessage() {
        assertThat(validator.validate(new RagSearchRequest("  ", null, 5)))
                .extracting(violation -> violation.getMessage())
                .containsExactly("检索内容不能为空");
    }

    @Test
    void nullableSubjectAndTopKAreAllowedForDefaultSearch() {
        assertThat(validator.validate(new RagSearchRequest("安全带", null, null))).isEmpty();
    }
}
