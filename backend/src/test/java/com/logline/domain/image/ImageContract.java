package com.logline.domain.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logline.ApiClient;
import com.logline.domain.image.api.ImageUsage;
import com.logline.domain.image.scheduler.CleanUpImages;
import com.logline.domain.image.scheduler.DeleteStoredFiles;
import com.logline.domain.image.scheduler.ReconcileStorage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** 저장소 구현(S3 호환, 로컬 폴더)마다 같은 시험을 돌린다. */
@ExtendWith(OutputCaptureExtension.class)
abstract class ImageContract extends ImageTestBase {

    @Autowired
    CleanUpImages cleanUp;

    @Autowired
    DeleteStoredFiles deletions;

    @Autowired
    ReconcileStorage reconcile;

    @Autowired
    ImageUsage usage;

    @Autowired
    TransactionTemplate transaction;

    /** N6 */
    @Test
    void storesFourFormatsAndKeepsGifFrames() throws Exception {
        ApiClient client = member("subject-1", "writer");

        assertStored(client, jpeg(), "image/jpeg", 40, 20);
        assertStored(client, TestImages.encode(TestImages.picture(40, 20), "png"), "image/png", 40, 20);
        assertStored(client, decodeBase64(TestImages.WEBP_LOSSY), "image/jpeg", 1, 1);
        assertStored(client, decodeBase64(TestImages.WEBP_ALPHA), "image/png", 1, 1);
        byte[] gif = assertStored(client, TestImages.gif(4, 4, 7, "secret-comment", "appended-tail"),
                "image/gif", 4, 4);

        assertThat(TestImages.frames(gif)).isEqualTo(7);
        String gifKey = db.sql("SELECT image_key FROM images WHERE content_type = 'image/gif'")
                .query(String.class).single();
        // 축소본은 첫 프레임이 아니라 화면의 크기다.
        assertThat(TestImages.decode(client.bytes("/api/images/" + gifKey + "?size=thumb").body()).getWidth())
                .isEqualTo(4);
        assertThat(TestImages.contains(gif, "NETSCAPE2.0")).isTrue();
        assertThat(TestImages.contains(gif, "secret-comment")).isFalse();
        assertThat(TestImages.contains(gif, "appended-tail")).isFalse();
        assertThat(usedBytes("writer")).isEqualTo(sumOfImages("writer")).isPositive();
        assertThat(storedFiles()).isEqualTo(10);
    }

    /** N7 */
    @Test
    void appliesRotationAndDropsLocation() throws Exception {
        ApiClient client = member("subject-1", "writer");
        byte[] photo = TestImages.withExif(jpeg(), 6, "GPS-37.5665N-126.9780E");

        JsonNode image = uploaded(client, photo);
        byte[] main = client.bytes(image.get("src").asString()).body();

        assertThat(image.get("width").asInt()).isEqualTo(20);
        assertThat(image.get("height").asInt()).isEqualTo(40);
        BufferedImage turned = TestImages.decode(main);
        // 시계 방향 90도: 왼쪽의 빨강이 위로 간다.
        assertThat(turned.getRGB(10, 5) >> 16 & 0xFF).isGreaterThan(200);
        assertThat(turned.getRGB(10, 35) & 0xFF).isGreaterThan(200);
        assertThat(TestImages.contains(main, "Exif")).isFalse();
        assertThat(TestImages.contains(main, "GPS-37")).isFalse();
    }

    @Test
    void shrinksLargeImagesAndMakesThumbnails() throws Exception {
        ApiClient client = member("subject-1", "writer");

        JsonNode image = uploaded(client, TestImages.encode(TestImages.picture(6000, 3000), "jpeg"));

        assertThat(image.get("width").asInt()).isEqualTo(2560);
        assertThat(image.get("height").asInt()).isEqualTo(1280);
        BufferedImage thumb = TestImages.decode(client.bytes(image.get("src").asString() + "?size=thumb").body());
        assertThat(thumb.getWidth()).isEqualTo(480);
        assertThat(thumb.getHeight()).isEqualTo(240);
    }

    @Test
    void onlyTheOwnerSeesTheImage() throws Exception {
        ApiClient owner = member("subject-1", "writer");
        ApiClient other = member("subject-2", "other");
        String src = uploaded(owner, jpeg()).get("src").asString();

        HttpResponse<byte[]> mine = owner.bytes(src);
        assertThat(mine.statusCode()).isEqualTo(200);
        assertThat(mine.headers().firstValue("Cache-Control")).contains("private, no-cache");
        assertThat(mine.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        String etag = mine.headers().firstValue("ETag").orElseThrow();
        assertThat(owner.bytes(src, "If-None-Match", etag).statusCode()).isEqualTo(304);

        // 남의 것은 ETag를 알아도, 없는 것과 똑같이 404다.
        HttpResponse<String> theirs = other.get(src, "If-None-Match", etag);
        HttpResponse<String> none = other.get("/api/images/AAAAAAAAAAAAAAAAAAAAAA");
        assertThat(theirs.statusCode()).isEqualTo(404);
        assertThat(none.statusCode()).isEqualTo(404);
        assertThat(ApiClient.json(theirs).get("errorCode")).isEqualTo(ApiClient.json(none).get("errorCode"));
        assertThat(ApiClient.json(theirs).get("message")).isEqualTo(ApiClient.json(none).get("message"));
        assertThat(owner.get("/api/images/..%2Fsecret").statusCode()).isIn(400, 404);
        assertThat(owner.get(src + "?size=huge").statusCode()).isEqualTo(422);
        assertThat(client().get(src).statusCode()).isEqualTo(401);
    }

    /** E22 */
    @Test
    void deletionKeepsTryingAndTheAddressIsGoneAtOnce(CapturedOutput output) throws Exception {
        ApiClient client = member("subject-1", "writer");
        String src = uploaded(client, jpeg()).get("src").asString();
        storage.failDeletes = true;
        db.sql("DELETE FROM images").update();

        assertThat(client.get(src).statusCode()).isEqualTo(404);
        assertThat(usedBytes("writer")).isZero();
        // 1분, 5분, 30분, 그 뒤 6시간
        for (Duration wait : List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30),
                Duration.ofHours(6))) {
            advance(Duration.ofSeconds(1));
            deletions.run();
            double minutes = db.sql("SELECT extract(epoch FROM next_attempt_at - now()) / 60"
                    + " FROM object_deletions").query(Double.class).single();
            double offset = SHIFT.get() / 60000.0;
            assertThat(minutes - offset).isBetween(wait.toMinutes() - 1.0, wait.toMinutes() + 1.0);
            advance(wait);
        }
        for (int i = 0; i < 6; i++) {
            deletions.run();
            advance(Duration.ofHours(6));
        }
        assertThat(db.sql("SELECT attempts FROM object_deletions").query(Integer.class).single()).isEqualTo(10);
        assertThat(output.getOut()).containsOnlyOnce("image_delete_failing");
        assertThat(storedFiles()).isEqualTo(2);

        storage.failDeletes = false;
        deletions.run();

        assertThat(storedFiles()).isZero();
        assertThat(count("object_deletions")).isZero();
    }

    /** E23: 주인 없는 파일은 적을 때만 지운다. */
    @Test
    void reconcileDeletesAFewOrphansButNotMany(CapturedOutput output) throws Exception {
        ApiClient client = member("subject-1", "writer");
        String kept = uploaded(client, jpeg()).get("imageKey").asString();
        String lost = uploaded(client, jpeg()).get("imageKey").asString();
        Path content = TestImages.file(files, jpeg());
        // 행이 있는 파일 300개를 더해 주인 없는 3개가 1% 아래가 되게 한다.
        for (int i = 0; i < 150; i++) {
            String key = key();
            db.sql("INSERT INTO images (blog_id, image_key, state, content_type, width, height, total_bytes)"
                    + " SELECT id, ?, 'READY', 'image/jpeg', 1, 1, 1 FROM blogs").param(key).update();
            storage.real.write("images/" + key + "/main", content, "image/jpeg");
            storage.real.write("images/" + key + "/thumb", content, "image/jpeg");
        }
        db.sql("UPDATE blogs SET image_bytes = image_bytes + 150").update();
        for (int i = 0; i < 3; i++) {
            storage.real.write("images/" + key() + "/main", content, "image/jpeg");
        }

        // 24시간이 안 된 파일은 그대로 둔다.
        assertThat(reconcile.run().scheduled()).isZero();
        advance(Duration.ofHours(25));
        storage.real.delete("images/" + lost + "/thumb");
        db.sql("UPDATE blogs SET image_bytes = image_bytes + 7").update();

        ReconcileStorage.Result result = reconcile.run();

        assertThat(result).isEqualTo(new ReconcileStorage.Result(3, 3, 1, 1));
        assertThat(output.getOut()).contains("image_files_missing", "image_usage_fixed");
        assertThat(usedBytes("writer")).isEqualTo(sumOfImages("writer"));
        deletions.run();
        assertThat(storedFiles()).isEqualTo(303);
        assertThat(client.bytes("/api/images/" + kept).statusCode()).isEqualTo(200);
        assertThat(count("images")).isEqualTo(152);

        for (int i = 0; i < 101; i++) {
            storage.real.write("images/" + key() + "/main", content, "image/jpeg");
        }
        advance(Duration.ofHours(25));

        assertThat(reconcile.run()).extracting(ReconcileStorage.Result::scheduled,
                ReconcileStorage.Result::orphans).containsExactly(0, 101);
        assertThat(output.getOut()).contains("image_orphans_not_deleted");
        assertThat(count("object_deletions")).isZero();
        assertThat(storedFiles()).isEqualTo(404);
    }

    @Test
    void cleanupRemovesOnlyOldUnusedAndAbandonedImages() throws Exception {
        ApiClient client = member("subject-1", "writer");
        String used = uploaded(client, jpeg()).get("imageKey").asString();
        String unused = uploaded(client, jpeg()).get("imageKey").asString();
        String abandoned = uploaded(client, jpeg()).get("imageKey").asString();
        long blog = blogId("writer");
        long post = post(blog);
        transaction.executeWithoutResult(s -> usage.replace(blog, post, List.of(used), List.of()));
        db.sql("UPDATE images SET state = 'PENDING' WHERE image_key = ?").param(abandoned).update();

        cleanUp.removeUnused();
        assertThat(count("images")).isEqualTo(3);

        advance(Duration.ofMinutes(61));
        cleanUp.removeUnused();
        assertThat(keys()).containsExactlyInAnyOrder(used, unused);
        // PENDING은 늦게 도착하는 쓰기를 기다려 10분 뒤에 파일을 지운다.
        deletions.run();
        assertThat(storedFiles()).isEqualTo(4);

        advance(Duration.ofHours(24));
        cleanUp.removeUnused();
        deletions.run();

        assertThat(keys()).containsExactly(used);
        assertThat(storedFiles()).isEqualTo(2);
        assertThat(usedBytes("writer")).isEqualTo(sumOfImages("writer"));
    }

    /** U5: 남의 것과 READY가 아닌 것은 글에 쓸 수 없고, 쓰이지 않게 되면 시각을 적는다. */
    @Test
    void usageAcceptsOnlyReadyImagesOfTheSameBlog() throws Exception {
        ApiClient client = member("subject-1", "writer");
        ApiClient other = member("subject-2", "other");
        String published = uploaded(client, jpeg()).get("imageKey").asString();
        String draft = uploaded(client, jpeg()).get("imageKey").asString();
        String pending = uploaded(client, jpeg()).get("imageKey").asString();
        String theirs = uploaded(other, jpeg()).get("imageKey").asString();
        db.sql("UPDATE images SET state = 'PENDING' WHERE image_key = ?").param(pending).update();
        long blog = blogId("writer");
        long post = post(blog);
        List<String> all = List.of(published, draft, pending, theirs, "AAAAAAAAAAAAAAAAAAAAAA", "bad key");

        Set<String> usableKeys = transaction.execute(s -> usage.usable(blog, all));
        assertThat(usableKeys).containsExactlyInAnyOrder(published, draft);
        transaction.executeWithoutResult(s -> usage.replace(blog, post, all, List.of(draft)));

        assertThat(links()).containsExactlyInAnyOrder(published + " true false", draft + " true true");
        assertThat(unused()).containsExactlyInAnyOrder(pending, theirs);

        transaction.executeWithoutResult(s -> usage.replace(blog, post, List.of(), List.of(draft)));
        assertThat(links()).containsExactly(draft + " false true");
        assertThat(unused()).containsExactlyInAnyOrder(published, pending, theirs);

        transaction.executeWithoutResult(s -> usage.replace(blog, post, List.of(published), List.of()));
        assertThat(unused()).containsExactlyInAnyOrder(draft, pending, theirs);
        assertThatThrownBy(() -> usage.replace(blog, post, List.of(), List.of()))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }

    /** A4 */
    @Test
    void storageRefusesToRunInsideATransaction() {
        Path content = TestImages.file(files, jpeg());
        String name = "images/AAAAAAAAAAAAAAAAAAAAAA/main";

        List<Runnable> calls = List.of(
                () -> storage.real.write(name, content, "image/jpeg"),
                () -> storage.real.read(name),
                () -> storage.real.delete(name),
                () -> storage.real.list());

        for (Runnable call : calls) {
            assertThatThrownBy(() -> transaction.executeWithoutResult(s -> call.run()))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("transaction");
        }
        assertThatThrownBy(() -> storage.real.write("images/../escape", content, "image/jpeg"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void withdrawalDuringAnUploadLeavesNothing() throws Exception {
        ApiClient client = member("subject-1", "writer");
        storage.beforeWrite = name -> {
            if (name.endsWith("/thumb")) {
                db.sql("DELETE FROM users").update();
            }
        };

        HttpResponse<String> response = client.upload(TestImages.file(files, jpeg()));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(401);
        assertThat(count("images")).isZero();
        assertThat(storedFiles()).isEqualTo(2);
        deletions.run();
        assertThat(storedFiles()).isZero();
        assertThat(count("object_deletions")).isZero();
    }

    /** C3: 10장 들어갈 자리에 20장을 동시에 올린다. */
    @Test
    void concurrentUploadsNeverPassTheQuota() throws Exception {
        ApiClient client = member("subject-1", "writer");
        long size = uploaded(client, jpeg()).get("usedBytes").asLong();
        long before = (1L << 30) - 10 * size;
        db.sql("UPDATE blogs SET image_bytes = ?").param(before).update();
        db.sql("UPDATE images SET unused_since = NULL").update();
        Path content = TestImages.file(files, jpeg());
        String token = client.token();

        List<Integer> statuses = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(20)) {
            List<Callable<Integer>> uploads = IntStream.range(0, 20)
                    .<Callable<Integer>>mapToObj(i -> () -> client.upload(content, token).statusCode())
                    .toList();
            for (var result : pool.invokeAll(uploads)) {
                statuses.add(result.get());
            }
        }

        System.out.println("C3 201=" + statuses.stream().filter(s -> s == 201).count()
                + " 409=" + statuses.stream().filter(s -> s == 409).count()
                + " usage=" + usedBytes("writer") + " quota=" + (1L << 30));
        assertThat(statuses).filteredOn(s -> s == 201).hasSize(10);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(10);
        assertThat(usedBytes("writer") - before).isEqualTo(sumOfImages("writer") - size);
        assertThat(usedBytes("writer")).isLessThanOrEqualTo(1L << 30);
        assertThat(count("images")).isEqualTo(11);
    }

    @Test
    void aFullQuotaFirstRemovesUnusedImagesAndReportsUsage() throws Exception {
        ApiClient client = member("subject-1", "writer");
        long size = uploaded(client, jpeg()).get("usedBytes").asLong();
        db.sql("UPDATE blogs SET image_bytes = ?").param(1L << 30).update();

        HttpResponse<String> full = client.upload(TestImages.file(files, jpeg()));

        assertThat(full.statusCode()).isEqualTo(409);
        assertThat(ApiClient.json(full).get("errorCode").asString()).isEqualTo("QUOTA_EXCEEDED");
        assertThat(ApiClient.json(full).get("details").get("usedBytes").asLong()).isEqualTo(1L << 30);

        advance(Duration.ofHours(25));
        // 쓰이지 않던 첫 이미지를 지워 자리가 생겼다.
        assertThat(uploaded(client, jpeg()).get("usedBytes").asLong()).isEqualTo(1L << 30);
        assertThat(count("images")).isEqualTo(1);
    }

    private byte[] assertStored(ApiClient client, byte[] content, String type, int width, int height)
            throws IOException, InterruptedException {
        JsonNode image = uploaded(client, content);
        assertThat(image.get("width").asInt()).isEqualTo(width);
        assertThat(image.get("height").asInt()).isEqualTo(height);
        HttpResponse<byte[]> main = client.bytes(image.get("src").asString());
        assertThat(main.headers().firstValue("Content-Type")).contains(type);
        // GIF를 읽으면 화면이 아니라 첫 프레임의 크기가 나온다.
        if (!type.equals("image/gif")) {
            assertThat(TestImages.decode(main.body()).getWidth()).isEqualTo(width);
        }
        assertThat(client.bytes(image.get("src").asString() + "?size=thumb").statusCode()).isEqualTo(200);
        return main.body();
    }

    private static byte[] decodeBase64(String value) {
        return java.util.Base64.getDecoder().decode(value);
    }

    private static String key() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    }

    private long blogId(String handle) {
        return db.sql("SELECT id FROM blogs WHERE handle = ?").param(handle).query(Long.class).single();
    }

    private long post(long blog) {
        return db.sql("INSERT INTO posts (blog_id, client_key) VALUES (?, ?) RETURNING id")
                .params(blog, UUID.randomUUID()).query(Long.class).single();
    }

    private Set<String> keys() {
        return Set.copyOf(db.sql("SELECT image_key FROM images").query(String.class).list());
    }

    private List<String> links() {
        return db.sql("SELECT i.image_key || ' ' || p.in_published::text || ' ' || p.in_draft::text"
                + " FROM post_images p JOIN images i ON i.id = p.image_id").query(String.class).list();
    }

    private List<String> unused() {
        return db.sql("SELECT image_key FROM images WHERE unused_since IS NOT NULL").query(String.class).list();
    }
}
