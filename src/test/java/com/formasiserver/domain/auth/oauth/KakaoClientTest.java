package com.formasiserver.domain.auth.oauth;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import java.net.SocketTimeoutException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class KakaoClientTest {

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final String adminKey = UUID.randomUUID().toString();
    private final KakaoClient client = new KakaoClient(builder.build(), adminKey);

    @Test
    void sendsKakaoIdWithTheAdminKeyAsFormData() {
        server.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "KakaoAK " + adminKey))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string("target_id_type=user_id&target_id=123"))
                .andRespond(withSuccess("{\"id\":123}", MediaType.APPLICATION_JSON));

        client.unlink("123");

        server.verify();
    }

    @Test
    void acceptsNotRegisteredUserAfterAnAmbiguousTimeout() {
        server.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andRespond(withException(new SocketTimeoutException()));
        server.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":-101}"));

        assertUnavailable(() -> client.unlink("123"));
        client.unlink("123");

        server.verify();
    }

    @Test
    void rejectsUnexpectedKakaoResponses() {
        server.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":-101}"));
        server.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andRespond(withSuccess("{\"id\":456}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://kapi.kakao.com/v1/user/unlink"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("invalid JSON"));

        assertUnavailable(() -> client.unlink("123"));
        assertUnavailable(() -> client.unlink("123"));
        assertUnavailable(() -> client.unlink("123"));
        assertUnavailable(() -> new KakaoClient(builder.build(), "").unlink("123"));

        server.verify();
    }

    private void assertUnavailable(Runnable call) {
        assertThatExceptionOfType(ApiException.class).isThrownBy(call::run)
                .matches(error -> error.getErrorCode() == ErrorCode.KAKAO_UNLINK_UNAVAILABLE)
                .withNoCause();
    }
}
