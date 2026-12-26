package com.formasiserver.domain.notification.entity;

import com.formasiserver.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WebPushRegistration extends BaseTimeEntity {

    @Id
    @Column(length = 22)
    private String fid;

    @Column(nullable = false)
    private UUID userId;

    @Nullable
    private Instant disabledAt;
}
