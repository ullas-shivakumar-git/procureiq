package com.ullas.procureiq.ai;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Fixed-capacity least-recently-used cache: a HashMap for O(1) lookup plus a doubly linked list for
 * O(1) recency updates and eviction.
 *
 * <p>Thread safety: one ReentrantLock guards the map and the list together, because a get() also
 * mutates the list (it moves the node to the front), so a read lock would not be enough. Hit/miss
 * counters are atomics so stats() can be read without taking the lock.
 *
 * <p>The JDK alternative is a LinkedHashMap with accessOrder=true and removeEldestEntry, wrapped in
 * Collections.synchronizedMap. This version is written out to control the locking and track stats.
 */
public class LruCache<K, V> {

    private static final class Node<K, V> {
        final K key;
        V value;
        Node<K, V> prev;
        Node<K, V> next;

        Node(K key, V value) {
            this.key = key;
            this.value = value;
        }
    }

    public record Stats(long hits, long misses, int size, int capacity) {
        public double hitRate() {
            long total = hits + misses;
            return total == 0 ? 0.0 : (double) hits / total;
        }
    }

    private final int capacity;
    private final Map<K, Node<K, V>> index;
    /** Sentinels: head.next is the most recently used entry, tail.prev the least. */
    private final Node<K, V> head = new Node<>(null, null);
    private final Node<K, V> tail = new Node<>(null, null);
    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();

    public LruCache(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.index = new HashMap<>(capacity * 4 / 3 + 1);
        head.next = tail;
        tail.prev = head;
    }

    /** Returns the value, or null on a miss. A hit marks the entry as most recently used. */
    public V get(K key) {
        lock.lock();
        try {
            Node<K, V> node = index.get(key);
            if (node == null) {
                misses.incrementAndGet();
                return null;
            }
            hits.incrementAndGet();
            moveToFront(node);
            return node.value;
        } finally {
            lock.unlock();
        }
    }

    public void put(K key, V value) {
        lock.lock();
        try {
            Node<K, V> node = index.get(key);
            if (node != null) {
                node.value = value;
                moveToFront(node);
                return;
            }
            if (index.size() == capacity) {
                Node<K, V> eldest = tail.prev;
                unlink(eldest);
                index.remove(eldest.key);
            }
            node = new Node<>(key, value);
            index.put(key, node);
            linkAtFront(node);
        } finally {
            lock.unlock();
        }
    }

    public int size() {
        lock.lock();
        try {
            return index.size();
        } finally {
            lock.unlock();
        }
    }

    public void clear() {
        lock.lock();
        try {
            index.clear();
            head.next = tail;
            tail.prev = head;
        } finally {
            lock.unlock();
        }
    }

    public Stats stats() {
        return new Stats(hits.get(), misses.get(), size(), capacity);
    }

    private void moveToFront(Node<K, V> node) {
        unlink(node);
        linkAtFront(node);
    }

    private void unlink(Node<K, V> node) {
        node.prev.next = node.next;
        node.next.prev = node.prev;
    }

    private void linkAtFront(Node<K, V> node) {
        node.next = head.next;
        node.prev = head;
        head.next.prev = node;
        head.next = node;
    }
}
