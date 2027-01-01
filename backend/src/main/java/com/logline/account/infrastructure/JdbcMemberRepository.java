package com.logline.account.infrastructure;

import com.logline.account.domain.Consent;
import com.logline.account.domain.Member;
import com.logline.account.domain.MemberRepository;
import com.logline.account.domain.SocialIdentity;
import com.logline.common.rule.Rule;
import com.logline.common.rule.RuleViolation;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcMemberRepository implements MemberRepository {

    private final JdbcClient db;

    JdbcMemberRepository(JdbcClient db) {
        this.db = db;
    }

    @Override
    public long add(Member member) {
        long id;
        try {
            id = db.sql("INSERT INTO users (social_provider, social_id, nickname) VALUES (?, ?, ?) RETURNING id")
                    .params(member.identity().provider().name(), member.identity().subject(),
                            member.nickname().value())
                    .query(Long.class)
                    .single();
        } catch (DuplicateKeyException e) {
            throw new RuleViolation(Rule.ALREADY_MEMBER);
        }
        for (Consent consent : member.consents()) {
            db.sql("INSERT INTO consents (user_id, type, document_version) VALUES (?, ?, ?)")
                    .params(id, consent.type().name(), consent.documentVersion())
                    .update();
        }
        return id;
    }

    @Override
    public Optional<Found> find(SocialIdentity identity) {
        return db.sql("SELECT u.id, b.handle FROM users u JOIN blogs b ON b.user_id = u.id"
                        + " WHERE u.social_provider = ? AND u.social_id = ?")
                .params(identity.provider().name(), identity.subject())
                .query((row, number) -> new Found(row.getLong("id"), row.getString("handle")))
                .optional();
    }

    @Override
    public boolean exists(long memberId) {
        return db.sql("SELECT EXISTS (SELECT 1 FROM users WHERE id = ?)")
                .param(memberId)
                .query(Boolean.class)
                .single();
    }
}
