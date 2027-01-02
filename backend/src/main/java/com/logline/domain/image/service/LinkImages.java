package com.logline.domain.image.service;

import com.logline.domain.image.api.ImageUsage;
import com.logline.domain.image.entity.ImageKey;
import com.logline.domain.image.repository.ImageRepository;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class LinkImages implements ImageUsage {

    private final ImageRepository images;
    private final Clock clock;

    LinkImages(ImageRepository images, Clock clock) {
        this.images = images;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<String> usable(long blogId, Collection<String> keys) {
        return Set.copyOf(images.readyIds(blogId, valid(keys)).keySet());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void replace(long blogId, long postId, Collection<String> publishedKeys, Collection<String> draftKeys) {
        Set<String> all = new HashSet<>(publishedKeys);
        all.addAll(draftKeys);
        Map<Long, boolean[]> links = new HashMap<>();
        images.readyIds(blogId, valid(all)).forEach((key, id) ->
                links.put(id, new boolean[] {publishedKeys.contains(key), draftKeys.contains(key)}));
        images.replaceLinks(postId, links, clock.instant());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void replaceDraft(long blogId, long postId, Collection<String> draftKeys) {
        Set<Long> published = images.publishedImages(postId);
        Map<Long, boolean[]> links = new HashMap<>();
        published.forEach(id -> links.put(id, new boolean[] {true, false}));
        images.readyIds(blogId, valid(draftKeys)).forEach((key, id) ->
                links.put(id, new boolean[] {published.contains(id), true}));
        images.replaceLinks(postId, links, clock.instant());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<Long> imagesOf(long postId) {
        return images.imagesOf(postId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteUnused(long blogId, Collection<Long> imageIds) {
        images.deleteUnused(blogId, imageIds);
    }

    private static List<String> valid(Collection<String> keys) {
        return keys.stream().filter(ImageKey::isValid).distinct().toList();
    }
}
