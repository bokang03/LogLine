package testsupport;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

/** 실행 폴더의 .env와 local 프로필로 설정만 읽어 DB 접속 값을 출력한다. DB나 Docker를 쓰지 않는다. */
public class PrintLocalDatasource {

    @Configuration(proxyBeanMethods = false)
    static class Nothing {
    }

    public static void main(String[] args) {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(Nothing.class)
                .web(WebApplicationType.NONE)
                .profiles("local")
                .run("--spring.docker.compose.enabled=false")) {
            for (String name : new String[] {"LOGLINE_DB_URL", "spring.datasource.url",
                    "spring.datasource.username", "spring.datasource.password"}) {
                System.out.println("VALUE " + name + "=[" + context.getEnvironment().getProperty(name) + "]");
            }
        }
    }
}
