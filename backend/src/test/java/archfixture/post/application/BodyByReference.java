package archfixture.post.application;

import archfixture.post.domain.SanitizedBody;
import java.util.function.Function;

public class BodyByReference {

    Function<String, SanitizedBody> factory() {
        return SanitizedBody::new;
    }
}
