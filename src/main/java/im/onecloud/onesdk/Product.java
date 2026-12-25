package im.onecloud.onesdk;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 카탈로그 상품({@code PUT /v1/catalog/products} 항목, 불변).
 *
 * <pre>{@code
 * Product.builder("p1").name("겨울 패딩").price(129000).salePrice(99000).currency("KRW")
 *     .url("https://shop.example.com/p1").image("https://shop.example.com/p1.jpg").stock(12).category("outer").build();
 * }</pre>
 */
public final class Product implements JsonWritable {
    private final Map<String, Object> map;

    private Product(Map<String, Object> map) {
        this.map = Collections.unmodifiableMap(map);
    }

    public static Builder builder(String productId) {
        return new Builder(productId);
    }

    public String getProductId() {
        return (String) map.get("productId");
    }

    @Override
    public Map<String, Object> toMap() {
        return map;
    }

    @Override
    public String toString() {
        return "Product" + map;
    }

    /** {@link Product} 빌더. 서버 필수 필드: productId · name · price · currency · url. */
    public static final class Builder {
        private final Map<String, Object> m = new LinkedHashMap<>();

        private Builder(String productId) {
            if (productId == null || productId.isEmpty()) throw Check.invalid("Product: productId 가 필요합니다");
            m.put("productId", productId);
        }

        public Builder name(String name) { return set("name", name); }
        public Builder price(Number price) { return set("price", price); }
        public Builder salePrice(Number salePrice) { return set("salePrice", salePrice); }
        /** ISO 4217(예: {@code KRW}). */
        public Builder currency(String currency) { return set("currency", currency); }
        public Builder stock(long stock) { return set("stock", stock); }
        public Builder url(String url) { return set("url", url); }
        public Builder image(String image) { return set("image", image); }
        public Builder category(String category) { return set("category", category); }

        /** 아직 메서드가 없는 필드를 JSON 키 이름 그대로 넣는다. null 은 빼고 보낸다. */
        public Builder set(String key, Object value) {
            Check.notNull(key, "key");
            if (value == null) m.remove(key);
            else m.put(key, value);
            return this;
        }

        public Product build() {
            return new Product(new LinkedHashMap<>(m));
        }
    }
}
