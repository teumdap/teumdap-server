package com.formasiserver.domain.helptime.entity;

import com.formasiserver.domain.user.entity.User;
import com.formasiserver.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "signup_bonus")
public class SignupBonus extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "granted_minutes", nullable = false, updatable = false)
    private long grantedMinutes;

    @Column(name = "granted_at", nullable = false)
    private Instant grantedAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "reclaimed_at")
    private Instant reclaimedAt;

    public static SignupBonus grant(User user, int minutes, Instant grantedAt) {
        SignupBonus bonus = new SignupBonus();
        bonus.user = user;
        bonus.grantedMinutes = minutes;
        bonus.grantedAt = grantedAt;
        bonus.expiresAt = grantedAt.plus(30, ChronoUnit.DAYS);
        return bonus;
    }

    public boolean isUsableAt(Instant now) {
        return reclaimedAt == null && !now.isBefore(grantedAt) && now.isBefore(expiresAt);
    }

    public boolean isDueForExpiryAt(Instant now) {
        return reclaimedAt == null && !now.isBefore(expiresAt);
    }

    public boolean wasReclaimedBeforeExpiry() {
        return reclaimedAt != null && reclaimedAt.isBefore(expiresAt);
    }

    public void reclaim(Instant now) {
        reclaimedAt = now;
    }
}
