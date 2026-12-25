package im.onecloud.onesdk;

import java.util.Map;

/** API JSON 으로 바뀌는 요청 객체(내부용). */
interface JsonWritable {
    /** API 필드 이름(camelCase) 그대로의 맵. */
    Map<String, Object> toMap();
}
