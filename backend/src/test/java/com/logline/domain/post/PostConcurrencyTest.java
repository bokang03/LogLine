package com.logline.domain.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.logline.ApiClient;
import com.logline.domain.image.repository.ImageRepository;
import com.logline.domain.image.scheduler.CleanUpImages;
import com.logline.domain.post.repository.PostRepository;
import com.logline.domain.post.scheduler.PurgeTrash;
import com.logline.domain.post.service.ChangePost;
import com.logline.domain.post.service.SavePost;
import com.logline.domain.post.service.Saved;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * C1, C2, C4와 세 가지. 실제 PostgreSQL에서 돈다. 글을 읽은 뒤와 이미지를 확인한 뒤에 잠깐 멈추게 해
 * 잠금이 없으면 반드시 겹치게 한다.
 */
class PostConcurrencyTest extends PostTestBase {

    private static final int REQUESTS = 20;
    private static final int ROUNDS = 100;

    @MockitoSpyBean
    PostRepository posts;

    @MockitoSpyBean
    ImageRepository images;

    @Autowired
    SavePost saves;

    @Autowired
    ChangePost changes;

    @Autowired
    PurgeTrash purge;

    @Autowired
    CleanUpImages cleanup;

    private final ExecutorService pool = Executors.newFixedThreadPool(REQUESTS);

    @AfterEach
    void stop() {
        pool.shutdownNow();
        reset(posts, images);
    }

    private void slowReads() {
        doAnswer(call -> pause(call.callRealMethod(), 20)).when(posts).find(anyLong(), anyLong());
        doAnswer(call -> pause(call.callRealMethod(), 20)).when(posts).findByClientKey(anyLong(), any());
    }

    private static Object pause(Object result, long millis) throws InterruptedException {
        Thread.sleep(millis);
        return result;
    }

    /** 모두 준비한 뒤 한꺼번에 보내고 결과를 모은다. */
    private <T> List<T> atOnce(List<Callable<T>> calls) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        for (Callable<T> call : calls) {
            futures.add(pool.submit(() -> {
                start.await();
                return call.call();
            }));
        }
        start.countDown();
        List<T> results = new ArrayList<>();
        for (Future<T> future : futures) {
            results.add(future.get(60, TimeUnit.SECONDS));
        }
        return results;
    }

    private static Map<Integer, Integer> statuses(List<HttpResponse<String>> responses) {
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        responses.stream().sorted(java.util.Comparator.comparingInt(HttpResponse::statusCode))
                .forEach(response -> counts.merge(response.statusCode(), 1, Integer::sum));
        return counts;
    }

    /** C1. 같은 버전으로 임시저장 10개와 발행 10개. */
    @Test
    void twentyWritesWithTheSameVersion() throws Exception {
        ApiClient client = member("s1", "writer");
        long id = create(client, content("글", "<p>처음</p>"));
        String token = client.token();
        slowReads();

        List<Callable<HttpResponse<String>>> calls = new ArrayList<>();
        for (int i = 0; i < REQUESTS; i++) {
            Map<String, Object> mine = content("글 " + i, "<p>" + i + "</p>");
            boolean publishing = i % 2 == 1;
            String path = "/api/posts/" + id + (publishing ? "/publication" : "/draft");
            String body = publishing ? publishBody(1, UUID.randomUUID(), "PUBLIC", mine) : draftBody(1, mine);
            calls.add(() -> client.send("PUT", path, body, "Origin", ApiClient.ORIGIN, "X-CSRF-TOKEN", token,
                    "Content-Type", "application/json"));
        }
        List<HttpResponse<String>> responses = atOnce(calls);

        System.out.println("C1 status=" + statuses(responses));
        assertThat(statuses(responses)).isEqualTo(Map.of(200, 1, 409, 19));
        String won = ApiClient.json(responses.stream().filter(r -> r.statusCode() == 200).findFirst().orElseThrow())
                .get("bodyHtml").asString();
        assertThat(detail(client, id).get("editing").get("bodyHtml").asString()).isEqualTo(won);
        assertThat(postRow(id).get("version")).isEqualTo(2);
    }

    /** C2. 같은 clientKey로 만들기 20개, 같은 publishKey로 발행 20개. */
    @Test
    void twentyResends() throws Exception {
        ApiClient client = member("s1", "writer");
        String token = client.token();
        slowReads();
        String creation = createBody(UUID.randomUUID(), content("글", "<p>a</p>"));
        // 절반은 같은 키에 다른 내용을 보낸다.
        String changed = creation.replace("<p>a</p>", "<p>b</p>");
        List<Callable<HttpResponse<String>>> mixed = new ArrayList<>(
                same(client, token, "POST", "/api/posts", creation).subList(0, REQUESTS / 2));
        mixed.addAll(same(client, token, "POST", "/api/posts", changed).subList(0, REQUESTS / 2));
        List<HttpResponse<String>> created = atOnce(mixed);

        System.out.println("C2 create status=" + statuses(created) + " posts=" + count("posts"));
        assertThat(statuses(created)).isEqualTo(Map.of(200, 19, 201, 1));
        assertThat(count("posts")).isEqualTo(1);
        assertThat(created.stream().map(HttpResponse::body).distinct()).hasSize(1);

        long id = ApiClient.json(created.getFirst()).get("id").asLong();
        String publication = publishBody(1, UUID.randomUUID(), "PUBLIC", content("글", "<p>a</p>"));
        assertThat(ApiClient.json(created.getFirst()).get("bodyHtml").asString())
                .isEqualTo(detail(client, id).get("editing").get("bodyHtml").asString());
        String url = "/api/posts/" + id + "/publication";
        List<Callable<HttpResponse<String>>> publications = new ArrayList<>(
                same(client, token, "PUT", url, publication).subList(0, REQUESTS / 2));
        publications.addAll(same(client, token, "PUT", url, publication.replace("<p>a</p>", "<p>c</p>"))
                .subList(0, REQUESTS / 2));
        List<HttpResponse<String>> published = atOnce(publications);

        System.out.println("C2 publish status=" + statuses(published) + " version=" + postRow(id).get("version"));
        assertThat(statuses(published)).isEqualTo(Map.of(200, 20));
        assertThat(published.stream().map(HttpResponse::body).distinct()).hasSize(1);
        assertThat(postRow(id).get("version")).isEqualTo(2);
        assertThat(ApiClient.json(published.getFirst()).get("bodyHtml").asString())
                .isEqualTo(detail(client, id).get("editing").get("bodyHtml").asString());
    }

    private List<Callable<HttpResponse<String>>> same(ApiClient client, String token, String method, String path,
            String body) {
        List<Callable<HttpResponse<String>>> calls = new ArrayList<>();
        for (int i = 0; i < REQUESTS; i++) {
            calls.add(() -> client.send(method, path, body, "Origin", ApiClient.ORIGIN, "X-CSRF-TOKEN", token,
                    "Content-Type", "application/json"));
        }
        return calls;
    }

    /** i) 발행 20개와 휴지통 이동이 겹친다. 휴지통 이동이 사라지지 않고, 발행은 많아야 하나다. */
    @Test
    void publishingOverlapsTrashing() throws Exception {
        ApiClient client = member("s1", "writer");
        long id = create(client, content("글", "<p>a</p>"));
        String token = client.token();
        slowReads();
        List<Callable<HttpResponse<String>>> calls = new ArrayList<>();
        for (int i = 0; i < REQUESTS; i++) {
            String body = publishBody(1, UUID.randomUUID(), "PUBLIC", content("글", "<p>" + i + "</p>"));
            calls.add(() -> client.send("PUT", "/api/posts/" + id + "/publication", body, "Origin", ApiClient.ORIGIN,
                    "X-CSRF-TOKEN", token, "Content-Type", "application/json"));
        }
        // 가운데에 끼워 넣는다.
        calls.add(REQUESTS / 2, () -> {
            Thread.sleep(40);
            return client.send("PUT", "/api/posts/" + id + "/trash", null, "Origin", ApiClient.ORIGIN,
                    "X-CSRF-TOKEN", token);
        });
        ExecutorService wider = Executors.newFixedThreadPool(REQUESTS + 1);
        List<HttpResponse<String>> responses = new ArrayList<>();
        try {
            for (Future<HttpResponse<String>> future : wider.invokeAll(calls)) {
                responses.add(future.get());
            }
        } finally {
            wider.shutdown();
        }

        Map<String, Object> row = postRow(id);
        long published = responses.stream().filter(r -> r.statusCode() == 200).count();
        System.out.println("i) status=" + statuses(responses) + " state=" + row.get("state") + " trashed="
                + (row.get("trashed_at") != null));
        assertThat(row.get("trashed_at")).as("휴지통 이동이 남는다").isNotNull();
        assertThat(published).isLessThanOrEqualTo(1);
        assertThat(statuses(responses).keySet()).isSubsetOf(200, 204, 409);
        assertThat(row.get("state")).isEqualTo(published == 1 ? "PUBLISHED" : "DRAFT");
        assertThat(row.get("version")).isEqualTo(published == 1 ? 2 : 1);
        assertThat(count("post_drafts")).isEqualTo(published == 1 ? 0 : 1);
    }

    /** 첫 작업이 블로그를 잠근 안에서 멈추면 둘째를 보낸다. */
    private record Race<A, B>(A first, B second) {
    }

    private <A, B> Race<A, B> race(AtomicReference<CountDownLatch> inside, Callable<A> first, Callable<B> second)
            throws Exception {
        CountDownLatch reached = new CountDownLatch(1);
        inside.set(reached);
        Future<A> one = pool.submit(first);
        assertThat(reached.await(30, TimeUnit.SECONDS)).isTrue();
        Future<B> two = pool.submit(second);
        return new Race<>(one.get(60, TimeUnit.SECONDS), two.get(60, TimeUnit.SECONDS));
    }

    private static <T> Callable<String> outcome(Callable<T> call) {
        return () -> {
            try {
                call.call();
                return "ok";
            } catch (RuleViolation e) {
                return e.rule().name();
            } catch (RuntimeException e) {
                return e.getClass().getSimpleName();
            }
        };
    }

    /** 잠긴 안에서 한 번만 신호를 주고 잠깐 머문다. */
    private static Object signal(AtomicReference<CountDownLatch> inside, Object result) throws InterruptedException {
        CountDownLatch latch = inside.getAndSet(null);
        if (latch != null) {
            latch.countDown();
            Thread.sleep(15);
        }
        return result;
    }

    private Saved created(long member, String body) {
        return saves.create(member, UUID.randomUUID(), input("글", body));
    }

    private boolean lists(Saved saved) {
        return saved.removed().stream().anyMatch(r -> r.name().equals("UNAVAILABLE"));
    }

    private boolean imageExists(String key) {
        return db.sql("SELECT count(*) FROM images WHERE image_key = ?").param(key).query(Long.class).single() == 1;
    }

    /** 올리기 횟수 제한(10분에 100장)을 넘기므로 올린 상태를 DB에 바로 만든다. */
    private String readyImage() {
        String key = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
        db.sql("UPDATE blogs SET image_bytes = image_bytes + 10").update();
        db.sql("INSERT INTO images (blog_id, image_key, content_type, width, height, total_bytes, state, created_at,"
                + " unused_since) SELECT id, ?, 'image/jpeg', 1, 1, 10, 'READY', now(), now() FROM blogs")
                .param(key).update();
        return key;
    }

    /** ii) 한 글의 영구 삭제와 같은 이미지를 쓰는 다른 글의 저장. 두 순서로 각각 100회. */
    @Test
    void permanentDeleteAgainstSaveOfTheSameImage() throws Exception {
        member("s1", "writer");
        long member = memberId("writer");
        AtomicReference<CountDownLatch> saveInside = new AtomicReference<>();
        AtomicReference<CountDownLatch> deleteInside = new AtomicReference<>();
        doAnswer(call -> {
            Object result = call.callRealMethod();
            // 저장이 잠근 안에서 이미지를 확인한 뒤
            if (db.sql("SELECT pg_current_xact_id_if_assigned() IS NOT NULL").query(Boolean.class).single()) {
                signal(saveInside, null);
            }
            return result;
        }).when(images).readyIds(anyLong(), any());
        doAnswer(call -> signal(deleteInside, call.callRealMethod())).when(images).imagesOf(anyLong());

        int broken = 0;
        Map<String, Integer> outcomes = new LinkedHashMap<>();
        String key = null;
        for (int round = 0; round < 2 * ROUNDS; round++) {
            boolean saveFirst = round % 2 == 0;
            if (key == null || !imageExists(key)) {
                key = readyImage();
            }
            String image = key;
            long doomed = created(member, img(image)).id();
            changes.trash(member, doomed);
            long other = created(member, "").id();
            AtomicReference<Saved> saved = new AtomicReference<>();
            Callable<String> save = outcome(() -> {
                saved.set(saves.saveDraft(member, other, 1, input("글", img(image))));
                return null;
            });
            Callable<String> delete = outcome(() -> {
                changes.delete(member, doomed);
                return null;
            });
            Race<String, String> race = saveFirst ? race(saveInside, save, delete) : race(deleteInside, delete, save);
            String saveResult = saveFirst ? race.first() : race.second();
            String deleteResult = saveFirst ? race.second() : race.first();
            boolean kept = saved.get() != null && saved.get().bodyHtml().contains(image);
            outcomes.merge((saveFirst ? "save-first" : "delete-first") + " save=" + saveResult + " delete="
                    + deleteResult + (kept ? " kept" : " dropped"), 1, Integer::sum);
            if (brokenLinks() > 0 || (kept && !imageExists(image))) {
                broken++;
            }
            if (saved.get() != null && !kept) {
                assertThat(lists(saved.get())).as("빠진 이미지는 알린다").isTrue();
            }
            // 다음 회를 위해 치운다.
            changes.trash(member, other);
            changes.delete(member, other);
        }

        System.out.println("ii) broken=" + broken + " " + outcomes);
        assertThat(broken).isZero();
        assertThat(outcomes).containsOnlyKeys("save-first save=ok delete=ok kept",
                "delete-first save=ok delete=ok dropped");
    }

    /** C4. 쓰지 않는 이미지 정리와 그 이미지를 쓰는 저장. 두 순서로 각각 100회. */
    @Test
    void cleanupAgainstSaveOfTheSameImage() throws Exception {
        member("s1", "writer");
        long member = memberId("writer");
        long post = created(member, "").id();
        long blog = db.sql("SELECT id FROM blogs").query(Long.class).single();
        AtomicReference<CountDownLatch> saveInside = new AtomicReference<>();
        doAnswer(call -> {
            Object result = call.callRealMethod();
            if (db.sql("SELECT pg_current_xact_id_if_assigned() IS NOT NULL").query(Boolean.class).single()) {
                signal(saveInside, null);
            }
            return result;
        }).when(images).readyIds(anyLong(), any());

        int broken = 0;
        Map<String, Integer> outcomes = new LinkedHashMap<>();
        String key = readyImage();
        long version = 1;
        for (int round = 0; round < 2 * ROUNDS; round++) {
            boolean saveFirst = round % 2 == 0;
            if (!imageExists(key)) {
                key = readyImage();
            }
            // 24시간 넘게 쓰지 않은 상태로 만든다.
            db.sql("UPDATE images SET unused_since = now() - interval '25 hours'").update();
            String image = key;
            long seen = version;
            AtomicReference<Saved> saved = new AtomicReference<>();
            Callable<String> save = outcome(() -> {
                saved.set(saves.saveDraft(member, post, seen, input("글", img(image))));
                return null;
            });
            Callable<String> clean = outcome(() -> {
                cleanup.removeUnused();
                return null;
            });
            String saveResult;
            if (saveFirst) {
                saveResult = race(saveInside, save, clean).first();
            } else {
                // 정리가 먼저 끝난다.
                pool.submit(clean).get(30, TimeUnit.SECONDS);
                saveResult = save.call();
            }
            boolean kept = saved.get() != null && saved.get().bodyHtml().contains(image);
            outcomes.merge((saveFirst ? "save-first " : "cleanup-first ") + saveResult
                    + (kept ? " kept" : " dropped"), 1, Integer::sum);
            if (brokenLinks() > 0 || (kept && !imageExists(image))) {
                broken++;
            }
            if (saved.get() != null) {
                if (!kept) {
                    assertThat(lists(saved.get())).isTrue();
                }
                version = saved.get().version();
            }
            version = saves.saveDraft(member, post, version, input("글", "")).version();
        }

        System.out.println("C4 broken=" + broken + " " + outcomes);
        assertThat(broken).isZero();
        assertThat(outcomes).containsOnlyKeys("save-first ok kept", "cleanup-first ok dropped");
        assertThat(blog).isPositive();
    }

    /** iii) 30일 자동 삭제와 복원. 복원이 성공으로 답한 글은 남아 있다. 두 순서로 각각 100회. */
    @Test
    void purgeAgainstRestore() throws Exception {
        member("s1", "writer");
        long member = memberId("writer");
        AtomicReference<CountDownLatch> inside = new AtomicReference<>();
        doAnswer(call -> signal(inside, call.callRealMethod())).when(posts).find(anyLong(), anyLong());

        int lost = 0;
        Map<String, Integer> outcomes = new LinkedHashMap<>();
        for (int round = 0; round < 2 * ROUNDS; round++) {
            boolean restoreFirst = round % 2 == 0;
            long id = created(member, "<p>a</p>").id();
            changes.trash(member, id);
            db.sql("UPDATE posts SET trashed_at = now() - interval '31 days' WHERE id = ?").param(id).update();
            Callable<String> restore = outcome(() -> {
                changes.restore(member, id);
                return null;
            });
            Callable<String> delete = () -> "deleted " + purge.run();
            Race<String, String> race = restoreFirst ? race(inside, restore, delete) : race(inside, delete, restore);
            String restored = restoreFirst ? race.first() : race.second();
            boolean exists = db.sql("SELECT count(*) FROM posts WHERE id = ?").param(id).query(Long.class).single() == 1;
            outcomes.merge((restoreFirst ? "restore-first " : "purge-first ") + "restore=" + restored + " "
                    + (restoreFirst ? race.second() : race.first()), 1, Integer::sum);
            if (restored.equals("ok") && !exists) {
                lost++;
            }
            db.sql("DELETE FROM posts WHERE id = ?").param(id).update();
        }

        System.out.println("iii) lost=" + lost + " " + outcomes);
        assertThat(lost).isZero();
        assertThat(outcomes).containsOnlyKeys("restore-first restore=ok deleted 0",
                "purge-first restore=" + Rule.NOT_FOUND.name() + " deleted 1");
    }

    /** 잠긴 채 2초를 넘기면 503이 아니라 한 번 다시 한 뒤 성공한다. */
    @Test
    void anotherWindowWaitsForTheLock() throws Exception {
        ApiClient client = member("s1", "writer");
        long id = create(client, content("글", ""));
        AtomicInteger calls = new AtomicInteger();
        doAnswer(call -> {
            Object result = call.callRealMethod();
            if (calls.incrementAndGet() == 2) {
                Thread.sleep(Duration.ofMillis(2_300));
            }
            return result;
        }).when(posts).find(anyLong(), anyLong());
        long started = System.nanoTime();
        List<Callable<Integer>> twice = new ArrayList<>();
        String token = client.token();
        for (int i = 0; i < 2; i++) {
            String path = "/api/posts/" + id + "/trash";
            twice.add(() -> client.send("PUT", path, null, "Origin", ApiClient.ORIGIN, "X-CSRF-TOKEN", token)
                    .statusCode());
        }
        calls.set(1);
        assertThat(atOnce(twice)).containsOnly(204);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isGreaterThan(Duration.ofSeconds(2));
    }
}
