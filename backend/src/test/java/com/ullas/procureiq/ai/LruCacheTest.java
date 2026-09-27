package com.ullas.procureiq.ai;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LruCacheTest {

    @Test
    void evictsLeastRecentlyUsed() {
        LruCache<String, Integer> cache = new LruCache<>(3);
        cache.put("a", 1);
        cache.put("b", 2);
        cache.put("c", 3);
        cache.put("d", 4); // evicts a

        assertThat(cache.get("a")).isNull();
        assertThat(cache.get("b")).isEqualTo(2);
        assertThat(cache.size()).isEqualTo(3);
    }

    @Test
    void getRefreshesRecency() {
        LruCache<String, Integer> cache = new LruCache<>(3);
        cache.put("a", 1);
        cache.put("b", 2);
        cache.put("c", 3);
        cache.get("a");      // a is now most recent, b is eldest
        cache.put("d", 4);   // evicts b

        assertThat(cache.get("b")).isNull();
        assertThat(cache.get("a")).isEqualTo(1);
        assertThat(cache.get("c")).isEqualTo(3);
        assertThat(cache.get("d")).isEqualTo(4);
    }

    @Test
    void putExistingKeyUpdatesValueAndRecencyWithoutGrowing() {
        LruCache<String, Integer> cache = new LruCache<>(2);
        cache.put("a", 1);
        cache.put("b", 2);
        cache.put("a", 10);  // a most recent
        cache.put("c", 3);   // evicts b

        assertThat(cache.get("a")).isEqualTo(10);
        assertThat(cache.get("b")).isNull();
        assertThat(cache.size()).isEqualTo(2);
    }

    @Test
    void tracksHitsAndMisses() {
        LruCache<String, Integer> cache = new LruCache<>(2);
        cache.put("a", 1);
        cache.get("a");
        cache.get("a");
        cache.get("zzz");

        LruCache.Stats stats = cache.stats();
        assertThat(stats.hits()).isEqualTo(2);
        assertThat(stats.misses()).isEqualTo(1);
        assertThat(stats.hitRate()).isCloseTo(2.0 / 3, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void capacityOfOneAndClear() {
        LruCache<String, Integer> cache = new LruCache<>(1);
        cache.put("a", 1);
        cache.put("b", 2);
        assertThat(cache.get("a")).isNull();
        cache.clear();
        assertThat(cache.size()).isZero();
        assertThat(cache.get("b")).isNull();
    }

    @Test
    void rejectsNonPositiveCapacity() {
        assertThatThrownBy(() -> new LruCache<>(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void concurrentAccessKeepsSizeBoundedAndListConsistent() throws Exception {
        int capacity = 50;
        LruCache<Integer, Integer> cache = new LruCache<>(capacity);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            int seed = t;
            futures.add(pool.submit(() -> {
                start.await();
                for (int i = 0; i < 5_000; i++) {
                    int key = (i * 31 + seed) % 200;
                    cache.put(key, key);
                    Integer v = cache.get((key + 7) % 200);
                    if (v != null) {
                        assertThat(v).isEqualTo((key + 7) % 200);
                    }
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();

        assertThat(cache.size()).isEqualTo(capacity);
        LruCache.Stats stats = cache.stats();
        assertThat(stats.hits() + stats.misses()).isEqualTo(threads * 5_000L);
    }
}
