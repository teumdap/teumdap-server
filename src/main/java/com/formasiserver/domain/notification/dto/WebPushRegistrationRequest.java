package com.formasiserver.domain.notification.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record WebPushRegistrationRequest(
        @Schema(description = "Firebase Web SDK의 onRegistered 콜백으로 받은 설치 ID")
        @NotNull @Pattern(regexp = "[c-f][A-Za-z0-9_-]{21}") String fid
) {
}
