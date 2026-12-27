package com.formasiserver.domain.helptime.service;

import com.formasiserver.domain.helptime.dto.request.HelpTimeFilter;
import com.formasiserver.domain.helptime.dto.response.HelpTimeHistoryResponse;
import com.formasiserver.domain.helptime.entity.SignupBonus;
import com.formasiserver.domain.helptime.entity.TimeAccount;
import com.formasiserver.domain.helptime.entity.TimeTransaction;
import com.formasiserver.domain.helptime.entity.TimeTransfer;
import com.formasiserver.domain.helptime.repository.SignupBonusRepository;
import com.formasiserver.domain.helptime.repository.TimeAccountRepository;
import com.formasiserver.domain.helptime.repository.TimeTransactionRepository;
import com.formasiserver.domain.helptime.repository.TimeTransferRepository;
import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.survey.entity.SurveyResponse;
import com.formasiserver.domain.survey.entity.SurveyStatus;
import com.formasiserver.domain.survey.entity.SurveyType;
import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class HelpTimeService {

    private final TimeAccountRepository timeAccountRepository;
    private final TimeTransactionRepository timeTransactionRepository;
    private final TimeTransferRepository timeTransferRepository;
    private final SignupBonusRepository signupBonusRepository;

    @Transactional(readOnly = true)
    public HelpTimeHistoryResponse getHistory(UUID userId, HelpTimeFilter filter) {
        return timeAccountRepository.findByUser_UserId(userId)
                .map(account -> new HelpTimeHistoryResponse(visibleBalance(account, userId, Instant.now()),
                        timeTransactionRepository.findHistory(account.getId(), filter)))
                .orElseGet(() -> new HelpTimeHistoryResponse(0, List.of()));
    }

    @Transactional(readOnly = true)
    public long getBalanceMinutes(UUID userId) {
        return timeAccountRepository.findByUser_UserId(userId)
                .map(account -> visibleBalance(account, userId, Instant.now())).orElse(0L);
    }

    @Transactional(readOnly = true)
    public boolean hasReceivedSignupBonus(UUID userId) {
        return signupBonusRepository.existsByUser_UserId(userId);
    }

    public long payForSurveyResponse(SurveyResponse response, Instant confirmedAt) {
        Survey survey = response.getSurvey();
        long surveyId = survey.getId();
        UUID userId = response.getUser().getUserId();
        TimeAccount reserve = timeAccountRepository.findForUpdateBySurvey_Id(surveyId)
                .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_SERVER_ERROR));
        TimeAccount recipient = timeAccountRepository.findForUpdateByUser_UserId(userId)
                .orElseGet(() -> timeAccountRepository.save(TimeAccount.forUser(response.getUser())));

        int minutes = response.getPaidMinutes();
        int usedBonus = reserve.spendSurveyReserve(minutes);
        boolean signupBenefit = survey.getSurveyType() == SurveyType.SIGNUP_BENEFIT;
        int bonusCredit = 0;
        if (signupBenefit) {
            signupBonusRepository.save(SignupBonus.grant(response.getUser(), minutes, confirmedAt));
            recipient.restoreBonusMinutes(minutes);
            bonusCredit = minutes;
        } else {
            recipient.earnSurveyMinutes(minutes);
        }
        TimeTransfer transfer = timeTransferRepository.save(signupBenefit
                ? TimeTransfer.forSignupBonusGrant(surveyId, response.getId())
                : TimeTransfer.forSurveyResponse(surveyId, response.getId()));
        timeTransactionRepository.saveAll(List.of(
                TimeTransaction.of(reserve, transfer, usedBonus - minutes, -usedBonus),
                TimeTransaction.of(recipient, transfer, minutes - bonusCredit, bonusCredit)
        ));
        return signupBenefit ? recipient.getBalanceMinutes() : visibleBalance(recipient, userId, confirmedAt);
    }

    @Transactional
    public void reclaimSurveyResponse(SurveyResponse response) {
        int minutes = requirePaidMinutes(response);

        Survey survey = response.getSurvey();
        UUID respondentId = response.getUser().getUserId();
        UUID reporterId = survey.getUser().getUserId();
        List<TimeAccount> accounts = timeAccountRepository.findUsersForUpdate(List.of(respondentId, reporterId), false);
        if (accounts.size() != 2) {
            throw new ApiException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        boolean respondentIsFirst = accounts.getFirst().getUser().getUserId().equals(respondentId);
        TimeAccount respondent = respondentIsFirst ? accounts.getFirst() : accounts.getLast();
        TimeAccount reporter = respondentIsFirst ? accounts.getLast() : accounts.getFirst();
        int bonus = survey.getSurveyType() == SurveyType.SIGNUP_BENEFIT
                ? reclaimSignupBonus(respondent, respondentId, minutes, Instant.now()) : 0;
        respondent.reclaimSurveyMinutes(minutes - bonus);
        reporter.earnSurveyMinutes(minutes);

        TimeTransfer transfer = timeTransferRepository.save(TimeTransfer.forReportReclaim(survey.getId(), response.getId()));
        timeTransactionRepository.saveAll(List.of(
                TimeTransaction.of(respondent, transfer, bonus - minutes, -bonus),
                TimeTransaction.of(reporter, transfer, minutes, 0)
        ));
    }

    @Transactional
    public int restoreReclaimedSurveyResponse(SurveyResponse response, boolean debitReporter) {
        int minutes = requirePaidMinutes(response);
        Survey survey = response.getSurvey();
        UUID respondentId = response.getUser().getUserId();
        UUID reporterId = survey.getUser().getUserId();
        if (debitReporter && survey.isSeedSurvey()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        List<UUID> userIds = debitReporter ? List.of(respondentId, reporterId) : List.of(respondentId);
        List<TimeAccount> accounts = timeAccountRepository.findUsersForUpdate(userIds, !debitReporter);
        TimeAccount respondent = findUserAccount(accounts, respondentId);
        TimeAccount fundingAccount = debitReporter ? findUserAccount(accounts, reporterId) : findIssuerAccount(accounts);
        fundingAccount.reclaimSurveyMinutes(minutes);
        respondent.earnSurveyMinutes(minutes);

        TimeTransfer transfer = timeTransferRepository.save(TimeTransfer.forReportCancellation(survey.getId(), response.getId()));
        timeTransactionRepository.saveAll(List.of(
                TimeTransaction.of(fundingAccount, transfer, -minutes, 0),
                TimeTransaction.of(respondent, transfer, minutes, 0)
        ));
        return debitReporter ? minutes : 0;
    }

    private static int requirePaidMinutes(SurveyResponse response) {
        Integer minutes = response.getPaidMinutes();
        if (minutes == null || minutes <= 0) {
            throw new ApiException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
        return minutes;
    }

    private int reclaimSignupBonus(TimeAccount respondent, UUID userId, int minutes, Instant now) {
        SignupBonus bonus = signupBonusRepository.findByUser_UserId(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_SERVER_ERROR));
        if (!bonus.isUsableAt(now)) {
            throw new ApiException(ErrorCode.REPORT_WINDOW_EXPIRED);
        }
        bonus.reclaim(now);
        return respondent.removeBonusMinutes(minutes);
    }

    @Transactional
    public void settleExpiredSignupBonus(UUID userId, Instant now) {
        List<TimeAccount> accounts = timeAccountRepository.findUsersForUpdate(List.of(userId), true);
        SignupBonus bonus = signupBonusRepository.findByUser_UserId(userId).orElse(null);
        if (bonus == null || !bonus.isDueForExpiryAt(now)) {
            return;
        }

        TimeAccount userAccount = findUserAccount(accounts, userId);
        int minutes = userAccount.removeBonusMinutes(Math.max(0, userAccount.getBonusBalance()));
        bonus.reclaim(now);
        if (minutes == 0) {
            return;
        }
        TimeAccount issuer = findIssuerAccount(accounts);
        issuer.earnSurveyMinutes(minutes);
        TimeTransfer transfer = timeTransferRepository.save(TimeTransfer.forSignupBonusExpiry());
        timeTransactionRepository.saveAll(List.of(
                TimeTransaction.of(userAccount, transfer, 0, -minutes),
                TimeTransaction.of(issuer, transfer, minutes, 0)
        ));
    }

    public void lockSurveyRefundAccounts(List<UUID> ownerIds) {
        timeAccountRepository.findUsersForUpdate(ownerIds, true);
    }

    public int refundSurveyReserve(Survey survey, @Nullable Long responseId, int minutes, Instant now) {
        TimeAccount reserve = timeAccountRepository.findForUpdateBySurvey_Id(survey.getId())
                .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_SERVER_ERROR));
        int bonus = reserve.spendSurveyReserve(minutes);
        UUID ownerId = survey.getUser().getUserId();
        // 다른 정산과 같은 순서로 계정을 잠근 뒤 혜택 상태를 확인한다.
        List<TimeAccount> refundAccounts = timeAccountRepository.findUsersForUpdate(List.of(ownerId), bonus > 0);
        SignupBonus signupBonus = bonus == 0 ? null : signupBonusRepository.findByUser_UserId(ownerId).orElse(null);
        boolean restoreBonus = signupBonus != null && signupBonus.isUsableAt(now);
        // 신고 회수 때 일반 잔액에서 이미 차감한 보관분은 일반 잔액으로 반환한다.
        int revokedBonus = signupBonus != null && signupBonus.wasReclaimedBeforeExpiry() ? bonus : 0;
        int regular = minutes - bonus + revokedBonus;
        int returnedBonus = restoreBonus ? bonus : 0;
        int expiredBonus = bonus - returnedBonus - revokedBonus;

        TimeTransfer transfer = timeTransferRepository.save(TimeTransfer.forSurveyCloseRefund(survey.getId(), responseId));
        List<TimeTransaction> entries = new ArrayList<>();
        entries.add(TimeTransaction.of(reserve, transfer, bonus - minutes, -bonus));
        if (regular + returnedBonus > 0) {
            TimeAccount owner = findUserAccount(refundAccounts, ownerId);
            owner.earnSurveyMinutes(regular);
            owner.restoreBonusMinutes(returnedBonus);
            entries.add(TimeTransaction.of(owner, transfer, regular, returnedBonus));
        }
        if (expiredBonus > 0) {
            TimeAccount issuer = findIssuerAccount(refundAccounts);
            issuer.earnSurveyMinutes(expiredBonus);
            entries.add(TimeTransaction.of(issuer, transfer, expiredBonus, 0));
        }
        timeTransactionRepository.saveAll(entries);
        return regular + returnedBonus;
    }

    @Transactional
    public long reserveForSurveyRegistration(Survey survey) {
        int requiredMinutes = Math.multiplyExact(survey.getPayMinutes(), survey.getTargetCount());
        if (survey.isSeedSurvey()) {
            TimeAccount issuer = lockBonusIssuer();
            issuer.reclaimSurveyMinutes(requiredMinutes);
            recordSurveyReservation(issuer, TimeAccount.forSurvey(survey), requiredMinutes, 0,
                    TimeTransfer.forSurveyRegistration(survey.getId()));
            return issuer.getBalanceMinutes();
        }

        UUID userId = survey.getUser().getUserId();
        TimeAccount userAccount = timeAccountRepository.findForUpdateByUser_UserId(userId)
                .orElseThrow(() -> insufficientHelpTimeForRegistration(requiredMinutes, 0));
        boolean bonusActive = isBonusUsable(userId, Instant.now());

        int reservedBonus = userAccount.tryReserveSurveyMinutes(requiredMinutes, bonusActive)
                .orElseThrow(() -> insufficientHelpTimeForRegistration(
                        requiredMinutes, userAccount.getAvailableMinutes(bonusActive)));
        recordSurveyReservation(userAccount, TimeAccount.forSurvey(survey), requiredMinutes, reservedBonus,
                TimeTransfer.forSurveyRegistration(survey.getId()));
        return userAccount.getBalanceMinutes();
    }

    public TargetIncreaseFunding quoteTargetIncrease(Survey survey, int fundingMinutes, int expiredRefundMinutes,
            Instant now) {
        UUID ownerId = survey.getUser().getUserId();
        SignupBonus bonus = signupBonusRepository.findByUser_UserId(ownerId).orElse(null);
        boolean bonusActive = bonus != null && bonus.isUsableAt(now);
        long availableMinutes = timeAccountRepository.findByUser_UserId(ownerId)
                .map(account -> account.getAvailableMinutes(bonusActive))
                .orElse(0L);
        if (survey.getStatus() == SurveyStatus.CLOSED) {
            TimeAccount reserve = timeAccountRepository.findBySurvey_Id(survey.getId())
                    .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_SERVER_ERROR));
            if (reserve.getBalanceMinutes() < expiredRefundMinutes) {
                throw new ApiException(ErrorCode.INTERNAL_SERVER_ERROR);
            }
            long remainingReserve = reserve.getBalanceMinutes() - expiredRefundMinutes;
            boolean refundToOwner = bonusActive || (bonus != null && bonus.wasReclaimedBeforeExpiry());
            int expiredBonus = refundToOwner ? 0 : Math.min(expiredRefundMinutes, reserve.getBonusBalance());
            return new TargetIncreaseFunding(additionalReserveNeeded(fundingMinutes, remainingReserve),
                    availableMinutes + expiredRefundMinutes - expiredBonus);
        }
        return new TargetIncreaseFunding(fundingMinutes, availableMinutes);
    }

    public long reserveForSurveyTargetIncrease(Survey survey, int fundingMinutes, int expectedRequiredMinutes, Instant now) {
        UUID ownerId = survey.getUser().getUserId();
        TimeAccount reserve = timeAccountRepository.findForUpdateBySurvey_Id(survey.getId())
                .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_SERVER_ERROR));
        int requiredMinutes = survey.getStatus() == SurveyStatus.CLOSED
                ? additionalReserveNeeded(fundingMinutes, reserve.getBalanceMinutes()) : fundingMinutes;
        if (requiredMinutes != expectedRequiredMinutes) {
            throw new ApiException(ErrorCode.SURVEY_RECRUITMENT_CHANGED);
        }
        TimeAccount owner = timeAccountRepository.findForUpdateByUser_UserId(ownerId)
                .orElseThrow(() -> insufficientHelpTimeForTargetIncrease(requiredMinutes, 0));
        boolean bonusActive = isBonusUsable(ownerId, now);
        int reservedBonus = owner.tryReserveSurveyMinutes(requiredMinutes, bonusActive)
                .orElseThrow(() -> insufficientHelpTimeForTargetIncrease(requiredMinutes, owner.getAvailableMinutes(bonusActive)));
        if (requiredMinutes > 0) {
            recordSurveyReservation(owner, reserve, requiredMinutes, reservedBonus,
                    TimeTransfer.forSurveyTargetIncrease(survey.getId()));
        }
        return owner.getBalanceMinutes();
    }

    private static int additionalReserveNeeded(int fundingMinutes, long currentReserveMinutes) {
        return Math.toIntExact(Math.max(0, fundingMinutes - currentReserveMinutes));
    }

    private boolean isBonusUsable(UUID ownerId, Instant now) {
        return signupBonusRepository.findByUser_UserId(ownerId).map(bonus -> bonus.isUsableAt(now)).orElse(false);
    }

    private long visibleBalance(TimeAccount account, UUID userId, Instant now) {
        if (account.getBonusBalance() > 0
                && signupBonusRepository.findByUser_UserId(userId).filter(bonus -> !bonus.isUsableAt(now)).isPresent()) {
            return account.getAvailableMinutes(false);
        }
        return account.getBalanceMinutes();
    }

    private static TimeAccount findUserAccount(List<TimeAccount> accounts, UUID userId) {
        return accounts.stream().filter(account -> account.getUser().getUserId().equals(userId))
                .findFirst().orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_SERVER_ERROR));
    }

    private static TimeAccount findIssuerAccount(List<TimeAccount> accounts) {
        return accounts.stream().filter(account -> "BONUS_ISSUER".equals(account.getOwnerType()))
                .findFirst().orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_SERVER_ERROR));
    }

    private TimeAccount lockBonusIssuer() {
        return timeAccountRepository.findForUpdateByOwnerType("BONUS_ISSUER")
                .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_SERVER_ERROR));
    }

    private void recordSurveyReservation(TimeAccount userAccount, TimeAccount reserve, int requiredMinutes, int reservedBonus,
            TimeTransfer reservation) {
        int regular = requiredMinutes - reservedBonus;
        reserve.earnSurveyMinutes(regular);
        reserve.restoreBonusMinutes(reservedBonus);
        timeAccountRepository.save(reserve);
        TimeTransfer transfer = timeTransferRepository.save(reservation);
        timeTransactionRepository.saveAll(List.of(
                TimeTransaction.of(userAccount, transfer, -regular, -reservedBonus),
                TimeTransaction.of(reserve, transfer, regular, reservedBonus)
        ));
    }

    private static ApiException insufficientHelpTimeForRegistration(int requiredMinutes, long availableMinutes) {
        String message = availableMinutes < 0
                ? "도움 시간이 마이너스인 동안은 설문을 올릴 수 없어요."
                : "%d분이 모자라요. 응답 수나 소요 시간을 줄여주세요.".formatted(requiredMinutes - availableMinutes);
        return ApiException.withMessage(ErrorCode.INSUFFICIENT_HELP_TIME, message);
    }

    private static ApiException insufficientHelpTimeForTargetIncrease(int requiredMinutes, long availableMinutes) {
        String message = availableMinutes < 0
                ? "도움 시간이 마이너스인 동안은 인원을 추가할 수 없어요."
                : "%d분이 모자라요. 추가할 인원을 줄이거나 도움 시간을 더 모아주세요.".formatted(requiredMinutes - availableMinutes);
        return ApiException.withMessage(ErrorCode.INSUFFICIENT_HELP_TIME, message);
    }

    public record TargetIncreaseFunding(int requiredMinutes, long availableMinutes) {
    }
}
