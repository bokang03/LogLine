package archfixture.domain.post.service;

import archfixture.domain.post.entity.SanitizedBody;
import java.util.function.Function;

public class BodyByReference {

    Function<String, SanitizedBody> factory() {
        return SanitizedBody::new;
    }
}
