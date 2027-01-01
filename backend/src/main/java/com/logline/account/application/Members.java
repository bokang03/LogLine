package com.logline.account.application;

import com.logline.account.domain.MemberRepository;
import com.logline.account.domain.SocialIdentity;
import com.logline.common.security.MemberDirectory;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
class Members implements MemberDirectory {

    private final MemberRepository members;

    Members(MemberRepository members) {
        this.members = members;
    }

    @Override
    public Optional<Long> findMemberId(String provider, String subject) {
        return members.findId(new SocialIdentity(SocialIdentity.Provider.valueOf(provider), subject));
    }

    @Override
    public boolean exists(long memberId) {
        return members.exists(memberId);
    }
}
