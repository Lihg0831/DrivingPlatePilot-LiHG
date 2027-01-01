package com.jiakao.ydt.studyplus.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class StudyCatalogVO {

    private int subject1Total;
    private int subject4Total;
    private List<LicenseOption> licenses;
    private List<SimpleOption> regions;
    private List<TopicOption> specialTopics;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LicenseOption {
        private String code;
        private String label;
        private String desc;
        private int subject1Count;
        private int subject4Count;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SimpleOption {
        private String code;
        private String label;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TopicOption {
        private String code;
        private String label;
        private int subject1Count;
        private int subject4Count;
    }
}
