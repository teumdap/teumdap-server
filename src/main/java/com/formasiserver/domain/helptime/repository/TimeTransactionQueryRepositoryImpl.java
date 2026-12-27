package com.formasiserver.domain.helptime.repository;

import static com.formasiserver.domain.helptime.entity.QSignupBonus.signupBonus;
import static com.formasiserver.domain.helptime.entity.QTimeAccount.timeAccount;
import static com.formasiserver.domain.helptime.entity.QTimeTransaction.timeTransaction;
import static com.formasiserver.domain.helptime.entity.QTimeTransfer.timeTransfer;
import static com.formasiserver.domain.survey.entity.QSurvey.survey;
import static com.formasiserver.domain.user.entity.User.WITHDRAWN_DISPLAY_NAME;

import com.formasiserver.domain.helptime.dto.request.HelpTimeFilter;
import com.formasiserver.domain.helptime.dto.response.HelpTimeTransactionResponse;
import com.formasiserver.domain.helptime.entity.QTimeAccount;
import com.formasiserver.domain.helptime.entity.QTimeTransaction;
import com.formasiserver.domain.survey.entity.QSurvey;
import com.formasiserver.domain.user.entity.QUser;
import com.formasiserver.domain.user.entity.UserStatus;
import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.CaseBuilder;
import com.querydsl.core.types.dsl.NumberExpression;
import com.querydsl.core.types.dsl.StringExpression;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAQueryFactory;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;

@RequiredArgsConstructor
public class TimeTransactionQueryRepositoryImpl implements TimeTransactionQueryRepository {

    private final JPAQueryFactory queryFactory;

    @Override
    public List<HelpTimeTransactionResponse> findHistory(long accountId, HelpTimeFilter filter) {
        NumberExpression<Long> changeMinutes = timeTransaction.amount.longValue().add(timeTransaction.bonusAmount);
        BooleanExpression matchesFilter = switch (filter) {
            case ALL -> changeMinutes.ne(0L);
            case EARNED -> changeMinutes.gt(0L);
            case SPENT -> changeMinutes.lt(0L);
        };

        return queryFactory.select(Projections.constructor(HelpTimeTransactionResponse.class,
                        timeTransaction.createdAt, timeTransfer.type, survey.title, changeMinutes,
                        timeTransaction.balanceAfter, signupBonus.expiresAt))
                .from(timeTransaction)
                .join(timeTransaction.account, timeAccount)
                .join(timeTransaction.transfer, timeTransfer)
                .leftJoin(survey).on(survey.id.eq(timeTransfer.surveyId))
                .leftJoin(signupBonus)
                .on(signupBonus.user.eq(timeAccount.user), timeTransfer.type.eq("SIGNUP_BONUS_GRANTED"))
                .where(timeAccount.id.eq(accountId), matchesFilter)
                .orderBy(timeTransaction.createdAt.desc(), timeTransaction.id.desc())
                .fetch();
    }

    @Override
    public Slice<SystemMovement> findSystemMovements(String keyword, Pageable pageable) {
        QTimeTransaction oppositeEntry = new QTimeTransaction("oppositeEntry");
        QTimeAccount oppositeAccount = new QTimeAccount("oppositeAccount");
        QTimeAccount issuer = new QTimeAccount("issuerAccount");
        QSurvey reserveSurvey = new QSurvey("reserveSurvey");
        QUser issuerUser = new QUser("issuerUser");
        QUser recipient = new QUser("recipient");
        QUser oppositeUser = new QUser("oppositeUser");

        NumberExpression<Long> change = timeTransaction.amount.longValue().add(timeTransaction.bonusAmount);
        NumberExpression<Long> oppositeChange = oppositeEntry.amount.longValue().add(oppositeEntry.bonusAmount);
        BooleanExpression oppositeSign = change.lt(0L).and(oppositeChange.gt(0L))
                .or(change.gt(0L).and(oppositeChange.lt(0L)));
        // 가입 혜택 지급에는 시스템 원장 행이 없으므로 응답자의 입금 행을 기준으로 조회한다.
        BooleanExpression signupGrant = timeTransfer.type.eq("SIGNUP_BONUS_GRANTED")
                .and(timeAccount.ownerType.eq("USER")).and(change.gt(0L));
        StringExpression recipientName = historyNickname(recipient);
        StringExpression oppositeName = historyNickname(oppositeUser);
        StringExpression counterparty = new CaseBuilder()
                .when(signupGrant).then(recipientName)
                .when(oppositeAccount.ownerType.eq("SURVEY")).then(reserveSurvey.title.prepend("보관: "))
                .otherwise(oppositeName);

        JPAQuery<SystemMovement> query = queryFactory.select(Projections.constructor(SystemMovement.class,
                        timeTransaction.createdAt, timeTransfer.type, survey.surveyType, issuerUser.nickname,
                        counterparty, signupGrant.or(change.lt(0L)), change.abs()))
                .from(timeTransaction)
                .join(timeTransaction.account, timeAccount)
                .join(timeTransaction.transfer, timeTransfer)
                .join(issuer).on(issuer.ownerType.eq("BONUS_ISSUER"))
                .join(issuer.user, issuerUser)
                .join(oppositeEntry).on(oppositeEntry.transfer.eq(timeTransfer), oppositeSign)
                .join(oppositeEntry.account, oppositeAccount)
                .leftJoin(timeAccount.user, recipient)
                .leftJoin(oppositeAccount.user, oppositeUser)
                .leftJoin(oppositeAccount.survey, reserveSurvey)
                .leftJoin(survey).on(survey.id.eq(timeTransfer.surveyId))
                .where(timeAccount.id.eq(issuer.id).or(signupGrant))
                .orderBy(timeTransaction.createdAt.desc(), timeTransaction.id.desc());

        if (!keyword.isEmpty()) {
            query.where(issuerUser.nickname.containsIgnoreCase(keyword)
                    .or(signupGrant.and(recipient.nickname.containsIgnoreCase(keyword)))
                    .or(timeAccount.id.eq(issuer.id).and(oppositeUser.nickname.containsIgnoreCase(keyword)
                            .or(reserveSurvey.title.containsIgnoreCase(keyword)))));
        }
        if (pageable.isPaged()) {
            query.offset(pageable.getOffset()).limit(pageable.getPageSize() + 1L);
        }

        List<SystemMovement> rows = query.fetch();
        boolean hasNext = pageable.isPaged() && rows.size() > pageable.getPageSize();
        return new SliceImpl<>(hasNext ? rows.subList(0, pageable.getPageSize()) : rows, pageable, hasNext);
    }

    private static StringExpression historyNickname(QUser user) {
        return new CaseBuilder().when(user.status.eq(UserStatus.WITHDRAWN))
                .then(WITHDRAWN_DISPLAY_NAME).otherwise(user.nickname);
    }
}
