package com.logline.domain.account.service;

import com.logline.domain.account.entity.SocialIdentity;
import com.logline.domain.account.repository.MemberRepository;
import com.logline.global.security.MemberDirectory;
import com.logline.global.security.SessionUser;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
class Members implements MemberDirectory {

    private final MemberRepository members;

    Members(MemberRepository members) {
        this.members = members;
    }

    @Override
    public Optional<SessionUser> findMember(String provider, String subject) {
        return members.find(new SocialIdentity(SocialIdentity.Provider.valueOf(provider), subject))
                .map(found -> SessionUser.member(found.id(), found.handle()));
    }

    @Override
    public boolean exists(long memberId) {
        return members.exists(memberId);
    }
}
