package com.jiakao.ydt.ocr;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.ocr.config.OcrProperties;
import com.jiakao.ydt.ocr.model.OcrDocType;
import com.jiakao.ydt.ocr.model.OcrResult;
import com.jiakao.ydt.ocr.provider.AliyunOcrAdapter;
import com.jiakao.ydt.ocr.provider.BaiduOcrAdapter;
import com.jiakao.ydt.ocr.provider.LocalMockOcrAdapter;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrProvidersTest {

    private static final byte[] SAMPLE_PNG = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x64, 0x00, 0x00, 0x00, 0x32
    };

    @Test
    void localMockOcrSupportsAllFourDocTypesAndTriggersLowConfidenceReviewWhenHinted() {
        LocalMockOcrAdapter adapter = new LocalMockOcrAdapter();
        assertThat(adapter.providerCode()).isEqualTo("LOCAL_MOCK");
        assertThat(adapter.isReady()).isTrue();

        for (OcrDocType docType : OcrDocType.values()) {
            OcrResult normal = adapter.recognize(docType, SAMPLE_PNG, "image/png", "normal_doc.png");
            assertThat(normal.degradedMock()).isTrue();
            assertThat(normal.avgConfidence()).isGreaterThanOrEqualTo(85.0);
            assertThat(normal.fields()).isNotEmpty();
            assertThat(normal.fields().values()).noneMatch(f -> f.needsReview());
        }

        OcrResult lowHint = adapter.recognize(OcrDocType.BUSINESS_LICENSE, SAMPLE_PNG, "image/png", "blur_license.png");
        assertThat(lowHint.fields().get("creditCode").confidence()).isLessThan(85.0);
        assertThat(lowHint.fields().get("creditCode").needsReview()).isTrue();

        byte[] lowSampleBytes = "LOW_CONF_SAMPLE".getBytes(StandardCharsets.UTF_8);
        OcrResult lowBytes = adapter.recognize(OcrDocType.ID_CARD_FRONT, lowSampleBytes, "image/jpeg");
        assertThat(lowBytes.fields().get("name").confidence()).isLessThan(85.0);
        assertThat(lowBytes.fields().get("name").needsReview()).isTrue();
    }

    @Test
    void aliyunAndBaiduAdaptersStaySafeWithoutKeysAndParseResponsesWhenReady() throws Exception {
        OcrProperties props = new OcrProperties();
        ObjectMapper mapper = new ObjectMapper();
        AliyunOcrAdapter aliyun = new AliyunOcrAdapter(props, mapper);
        BaiduOcrAdapter baidu = new BaiduOcrAdapter(props, mapper);

        assertThat(aliyun.isReady()).isFalse();
        assertThat(baidu.isReady()).isFalse();
        assertThatThrownBy(() -> aliyun.recognize(OcrDocType.ID_CARD_FRONT, SAMPLE_PNG, "image/png"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> baidu.recognize(OcrDocType.ID_CARD_FRONT, SAMPLE_PNG, "image/png"))
                .isInstanceOf(BusinessException.class);

        props.getAliyun().setAccessKeyId("ak");
        props.getAliyun().setAccessKeySecret("sk");
        assertThat(aliyun.isReady()).isTrue();

        props.getBaidu().setApiKey("bk");
        props.getBaidu().setSecretKey("bs");
        assertThat(baidu.isReady()).isTrue();

        // Parse sample Aliyun JSON via package-private parser hook in testable subclass
        class TestableAliyun extends AliyunOcrAdapter {
            TestableAliyun() { super(props, mapper); }
            OcrResult parse(OcrDocType t, String json) {
                try {
                    var m = AliyunOcrAdapter.class.getDeclaredMethod("parseAliyunResponse", OcrDocType.class, String.class);
                    m.setAccessible(true);
                    return (OcrResult) m.invoke(this, t, json);
                } catch (Exception e) { throw new RuntimeException(e); }
            }
        }
        String aliyunIdJson = "{\"Data\":{\"data\":{\"face\":{\"confidence\":0.96,\"data\":{\"name\":\"李四\",\"sex\":\"男\",\"birthDate\":\"1995-01-02\",\"address\":\"武汉\",\"idNumber\":\"420101199501021234\"}}}}}";
        OcrResult parsedAli = new TestableAliyun().parse(OcrDocType.ID_CARD_FRONT, aliyunIdJson);
        assertThat(parsedAli.provider()).isEqualTo("ALIYUN");
        assertThat(parsedAli.fields().get("name").value()).isEqualTo("李四");
        assertThat(parsedAli.fields().get("idCardNo").value()).isEqualTo("420101199501021234");

        class TestableBaidu extends BaiduOcrAdapter {
            TestableBaidu() { super(props, mapper); }
            OcrResult parse(OcrDocType t, String json) {
                try {
                    var m = BaiduOcrAdapter.class.getDeclaredMethod("parseBaiduResponse", OcrDocType.class, String.class);
                    m.setAccessible(true);
                    return (OcrResult) m.invoke(this, t, json);
                } catch (Exception e) { throw new RuntimeException(e); }
            }
        }
        String baiduLicJson = "{\"words_result\":{\"单位名称\":{\"words\":\"长江驾校\"},\"社会信用代码\":{\"words\":\"91420100123456789X\"},\"法人\":{\"words\":\"王五\"},\"有效期\":{\"words\":\"长期\"}}}";
        OcrResult parsedBaidu = new TestableBaidu().parse(OcrDocType.BUSINESS_LICENSE, baiduLicJson);
        assertThat(parsedBaidu.provider()).isEqualTo("BAIDU");
        assertThat(parsedBaidu.fields().get("companyName").value()).isEqualTo("长江驾校");
        assertThat(parsedBaidu.fields().get("creditCode").value()).isEqualTo("91420100123456789X");
    }
}
