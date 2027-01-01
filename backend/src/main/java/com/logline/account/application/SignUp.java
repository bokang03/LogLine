package com.logline.account.application;

import com.logline.account.domain.Member;
import com.logline.account.domain.MemberRepository;
import com.logline.account.domain.Nickname;
import com.logline.account.domain.SocialIdentity;
import com.logline.blog.api.BlogOpening;
import com.logline.common.legal.DocumentVersions;
import com.logline.common.rule.FieldCheck;
import com.logline.common.tx.LockRetry;
import org.springframework.stereotype.Service;

/** 가입. 사용자, 동의, 블로그를 한 트랜잭션으로 저장한다. */
@Service
public class SignUp {

    public record Command(String nickname, String handle, String blogName, boolean terms, boolean privacy,
            boolean age14) {
    }

    private final MemberRepository members;
    private final BlogOpening blogs;
    private final LockRetry retry;

    SignUp(MemberRepository members, BlogOpening blogs, LockRetry retry) {
        this.members = members;
        this.blogs = blogs;
        this.retry = retry;
    }

    public long signUp(String provider, String subject, Command command) {
        FieldCheck fields = new FieldCheck();
        Nickname nickname = fields.check(() -> new Nickname(command.nickname()));
        blogs.check(fields, command.handle(), command.blogName());
        fields.throwIfInvalid();

        Member member = Member.join(new SocialIdentity(SocialIdentity.Provider.valueOf(provider), subject),
                nickname, command.terms(), command.privacy(), command.age14(),
                DocumentVersions.TERMS, DocumentVersions.PRIVACY);
        blogs.checkAllowed(command.handle());

        return retry.inTransaction(() -> {
            long id = members.add(member);
            blogs.open(id, command.handle(), command.blogName(), member.nickname().value());
            return id;
        });
    }
}
