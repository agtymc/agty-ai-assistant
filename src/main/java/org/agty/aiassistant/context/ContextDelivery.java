package org.agty.aiassistant.context;

import org.agty.aiassistant.chat.UserMessageEnvelope;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Runtime-only receipts. Restarting the IDE conservatively sends the selected sources again. */
public final class ContextDelivery {
    private record Receipt(long sequence, String hash) { }
    private final Map<String, Receipt> sent = new HashMap<>();
    private String scope = "";
    private long generation, sequence;

    public synchronized void clear() { sent.clear(); generation++; }

    public synchronized Delivery prepare(String scope, List<ContextItem> sources, String prompt) {
        if (!this.scope.equals(scope)) { clear(); this.scope = scope; }
        String oldBlock = new CollectedContext(sources, List.of()).promptBlock();
        if (sources.isEmpty() || UserMessageEnvelope.replacePrefixBlock(prompt, oldBlock, oldBlock) == null)
            return new Delivery(prompt, Map.of(), generation, ++sequence);
        Map<String, String> hashes = new HashMap<>();
        List<ContextItem> changed = new ArrayList<>();
        List<String> reused = new ArrayList<>();
        for (var source : sources) {
            String key = source.location(), hash = hash(source.text());
            hashes.put(key, hash);
            var receipt = sent.get(key);
            if (receipt != null && receipt.hash.equals(hash)) reused.add(key);
            else changed.add(source);
        }
        if (!reused.isEmpty()) {
            String newBlock = new CollectedContext(changed, List.of()).promptBlock()
                    + "Unchanged IDE context already supplied in this conversation: " + String.join(", ", reused) + ".\n\n";
            // Replace only inside a verified service prefix, never inside user text.
            String replaced = UserMessageEnvelope.replacePrefixBlock(prompt, oldBlock, newBlock);
            if (replaced == null) return new Delivery(prompt, Map.of(), generation, ++sequence);
            prompt = replaced;
        }
        return new Delivery(prompt, hashes, generation, ++sequence);
    }

    public final class Delivery {
        private final String prompt;
        private final Map<String, String> hashes;
        private final long generation, sequence;
        private Delivery(String prompt, Map<String, String> hashes, long generation, long sequence) {
            this.prompt = prompt; this.hashes = hashes; this.generation = generation; this.sequence = sequence;
        }
        public String prompt() { return prompt; }
        public void delivered() {
            synchronized (ContextDelivery.this) {
                if (generation != ContextDelivery.this.generation) return;
                hashes.forEach((key, hash) -> {
                    var old = sent.get(key);
                    if (old == null || old.sequence < sequence) sent.put(key, new Receipt(sequence, hash));
                });
                if (sent.size() > 256) clear();
            }
        }
    }
    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
