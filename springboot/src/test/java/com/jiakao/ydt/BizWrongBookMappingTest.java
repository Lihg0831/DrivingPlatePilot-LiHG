package com.jiakao.ydt;

import com.baomidou.mybatisplus.annotation.TableField;
import com.jiakao.ydt.entity.BizWrongBook;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.assertj.core.api.Assertions.assertThat;

class BizWrongBookMappingTest {

    @Test
    void mapsWrongTimesToCurrentSqlColumn() throws Exception {
        assertThat(tableFieldValue("wrongTimes")).isEqualTo("wrong_count");
    }

    @Test
    void mapsLastWrongAtToCurrentSqlColumn() throws Exception {
        assertThat(tableFieldValue("lastWrongAt")).isEqualTo("update_time");
    }

    @Test
    void mapsLastWrongAnswerToCurrentSqlColumn() throws Exception {
        assertThat(tableFieldValue("lastWrongAnswer")).isEqualTo("last_wrong_answer");
    }

    @Test
    void mapsCorrectAnswerToCurrentSqlColumn() throws Exception {
        assertThat(tableFieldValue("correctAnswer")).isEqualTo("correct_answer");
    }

    private static String tableFieldValue(String fieldName) throws NoSuchFieldException {
        Field field = BizWrongBook.class.getDeclaredField(fieldName);
        TableField tableField = field.getAnnotation(TableField.class);
        return tableField == null ? null : tableField.value();
    }
}
