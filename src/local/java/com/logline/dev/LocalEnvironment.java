package com.logline.dev;

import com.logline.common.config.DevelopmentEnvironment;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** 이 빈은 local 소스 세트에만 있으므로, 배포 파일에서는 프로필을 local로 바꿔도 운영 검사를 완화할 수 없다. */
@Component
@Profile("local")
class LocalEnvironment implements DevelopmentEnvironment {
}
