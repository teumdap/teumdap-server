package com.formasiserver.domain.auth.oauth;

import com.formasiserver.domain.auth.security.AuthProperties;
import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import java.net.URI;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class KakaoClient {

    private static final int NOT_REGISTERED_USER = -101;

    private final RestClient client;
    private final String adminKey;
    private final URI unlinkUrl;

    @Autowired
    public KakaoClient(JdkClientHttpRequestFactory kakaoRequestFactory, AuthProperties authProperties) {
        this(RestClient.builder().requestFactory(kakaoRequestFactory).build(),
                authProperties.kakaoAdminKey(), authProperties.kakaoUnlinkUrl());
    }

    KakaoClient(RestClient client, String adminKey, URI unlinkUrl) {
        this.client = client;
        this.adminKey = adminKey;
        this.unlinkUrl = unlinkUrl;
    }

    public void unlink(String kakaoId) {
        if (!StringUtils.hasText(adminKey)) {
            throw new ApiException(ErrorCode.KAKAO_UNLINK_UNAVAILABLE);
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("target_id_type", "user_id");
        form.add("target_id", kakaoId);

        try {
            client.post()
                    .uri(unlinkUrl)
                    .header(HttpHeaders.AUTHORIZATION, "KakaoAK " + adminKey)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .exchange((request, response) -> {
                        if (response.getStatusCode().is2xxSuccessful()) {
                            UnlinkResponse result = response.bodyTo(UnlinkResponse.class);
                            if (result != null && result.id() != null && kakaoId.equals(result.id().toString())) {
                                return null;
                            }
                        } else if (response.getStatusCode().value() == 400) {
                            KakaoError error = response.bodyTo(KakaoError.class);
                            if (error != null && Integer.valueOf(NOT_REGISTERED_USER).equals(error.code())) {
                                return null;
                            }
                        }
                        throw new ApiException(ErrorCode.KAKAO_UNLINK_UNAVAILABLE);
                    });
        } catch (RestClientException exception) {
            throw new ApiException(ErrorCode.KAKAO_UNLINK_UNAVAILABLE);
        }
    }

    private record UnlinkResponse(Long id) {
    }

    private record KakaoError(Integer code) {
    }
}
