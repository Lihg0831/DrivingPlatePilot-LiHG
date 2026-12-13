package com.jiakao.ydt.agent.graph.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 一次性读取 YAML 图注册表并绑定为不可变 {@link AgentGraphDefinition} 列表。
 *
 * <p>默认只读取 {@code classpath:agent-graphs.yml}；构造时可传入任意 {@link Resource}，
 * 供测试侧（{@code agent-graphs-test.yml}）复用同一条严格绑定路径。</p>
 *
 * <p><b>严格绑定</b>：绑定用的 {@link ObjectMapper} 同时开启
 * {@code FAIL_ON_UNKNOWN_PROPERTIES}、{@code FAIL_ON_MISSING_CREATOR_PROPERTIES} 与
 * {@code FAIL_ON_NULL_FOR_PRIMITIVES}。因此 camelCase 的 {@code isFinalAuthor}/{@code outputKey}
 * 会作为未知属性报错，缺失的 {@code is_final_author} 会作为缺失 creator 属性报错，
 * 都不会静默落成 {@code null}/{@code false}；supervisor 块里的 {@code tools}/{@code output_key}
 * 也因为 record 没有对应组件而被同一条未知属性规则拒绝。</p>
 *
 * <p>未知键还会先被 {@link #rejectUnknownKeys} 按 record 元数据查一遍，因为它比 Jackson 更早、
 * 也更准确地指出写错的键名（Jackson 要等 creator 填满后才报告未知键）。</p>
 *
 * <p>解析器说明：本模块的 classpath 只有 {@code org.yaml:snakeyaml}（没有
 * {@code jackson-dataformat-yaml}，且本任务不改动 {@code pom.xml}），所以先用 SnakeYAML
 * 解析成树，再用上面的严格 mapper 逐图绑定。失败语义与直接使用 {@code YAMLMapper} 一致。</p>
 */
public final class AgentGraphConfigurationLoader {

    /** 生产图注册表的 classpath 位置。 */
    public static final String DEFAULT_RESOURCE_PATH = "agent-graphs.yml";

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(AgentGraphConfigurationLoader.class);
    private static final String REGISTRY_NAME = DEFAULT_RESOURCE_PATH;
    private static final String GRAPHS_KEY = "graphs";
    private static final String CONTRACT_VERSION_KEY = "contract_version";
    private static final String SHARED_CONTRACTS_KEY = "shared_contracts";
    private static final Set<String> ALLOWED_ROOT_KEYS = Set.of(
            GRAPHS_KEY, CONTRACT_VERSION_KEY, SHARED_CONTRACTS_KEY);
    private static final Pattern CONTRACT_PLACEHOLDER = Pattern.compile("\\$\\{contract:([A-Za-z0-9_.-]+)}");

    /**
     * 加载结果快照：包含可选契约版本、共享契约字典与已展开提示词的图定义列表。
     */
    public record LoadedGraphRegistry(
            String contractVersion,
            Map<String, List<String>> sharedContracts,
            List<AgentGraphDefinition> graphs) {
    }

    /**
     * 严格绑定 mapper：未知属性、缺失 creator 属性、null 进基本类型都必须失败。
     */
    private static final ObjectMapper STRICT_MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);

    private final Resource resource;

    public AgentGraphConfigurationLoader() {
        this(new ClassPathResource(DEFAULT_RESOURCE_PATH));
    }

    public AgentGraphConfigurationLoader(Resource resource) {
        this.resource = Objects.requireNonNull(resource, "resource");
    }

    /**
     * @return 不可变的图定义列表，顺序与 YAML 中一致
     * @throws IllegalStateException 资源不可读、结构非法或绑定失败
     */
    public List<AgentGraphDefinition> load() {
        return loadRegistry().graphs();
    }

    /**
     * 读取完整注册表元数据（{@code contract_version}、{@code shared_contracts}）与图定义列表。
     *
     * @return 不可变的注册表快照
     * @throws IllegalStateException 资源不可读、顶层键非法、契约结构非法或图绑定失败
     */
    public LoadedGraphRegistry loadRegistry() {
        Map<String, Object> root = readRoot();
        rejectUnknownRootKeys(root);
        String contractVersion = parseContractVersion(root.get(CONTRACT_VERSION_KEY));
        Map<String, List<String>> sharedContracts = parseSharedContracts(root.get(SHARED_CONTRACTS_KEY));

        Object graphs = root.get(GRAPHS_KEY);
        if (!(graphs instanceof List<?> entries) || entries.isEmpty()) {
            throw new IllegalStateException(REGISTRY_NAME
                    + " 缺少非空的 graphs 根节点（顶层必须是 graphs: 列表）");
        }
        List<AgentGraphDefinition> definitions = new ArrayList<>(entries.size());
        for (int index = 0; index < entries.size(); index++) {
            definitions.add(bind(entries.get(index), index, sharedContracts));
        }
        return new LoadedGraphRegistry(contractVersion, sharedContracts, List.copyOf(definitions));
    }

    private static void rejectUnknownRootKeys(Map<String, Object> root) {
        for (String key : root.keySet()) {
            if (!ALLOWED_ROOT_KEYS.contains(key)) {
                throw new IllegalStateException(REGISTRY_NAME + " 顶层存在未知键 " + key
                        + "（允许的键: " + String.join(", ", ALLOWED_ROOT_KEYS) + "）");
            }
        }
    }

    private static String parseContractVersion(Object raw) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof String text) || text.isBlank()) {
            throw new IllegalStateException(REGISTRY_NAME + " contract_version 必须是非空字符串");
        }
        return text.trim();
    }

    private static Map<String, List<String>> parseSharedContracts(Object raw) {
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> rawMap)) {
            throw new IllegalStateException(REGISTRY_NAME + " shared_contracts 必须是 YAML 映射");
        }
        Map<String, List<String>> parsed = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
            String name = entry.getKey() == null ? "" : String.valueOf(entry.getKey()).trim();
            if (name.isEmpty()) {
                throw new IllegalStateException(REGISTRY_NAME + " shared_contracts 存在空契约名");
            }
            Object value = entry.getValue();
            if (!(value instanceof List<?> rawLines) || rawLines.isEmpty()) {
                throw new IllegalStateException(REGISTRY_NAME + " shared_contracts." + name + " 必须是非空字符串列表");
            }
            List<String> lines = new ArrayList<>(rawLines.size());
            for (int i = 0; i < rawLines.size(); i++) {
                Object item = rawLines.get(i);
                if (!(item instanceof String line) || line.isBlank()) {
                    throw new IllegalStateException(REGISTRY_NAME + " shared_contracts." + name + "[" + i + "] 必须是非空字符串");
                }
                lines.add(line);
            }
            parsed.put(name, List.copyOf(lines));
        }
        return Map.copyOf(parsed);
    }

    private Map<String, Object> readRoot() {
        try (InputStream input = resource.getInputStream()) {
            Object loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(input);
            if (!(loaded instanceof Map<?, ?> rawRoot)) {
                throw new IllegalStateException(REGISTRY_NAME + " 顶层结构必须是 YAML 映射");
            }
            Map<String, Object> root = new LinkedHashMap<>();
            rawRoot.forEach((key, value) -> root.put(String.valueOf(key), value));
            return root;
        } catch (IOException ex) {
            throw new IllegalStateException(REGISTRY_NAME + " 无法读取: " + resource.getDescription(), ex);
        }
    }

    private AgentGraphDefinition bind(Object node, int index, Map<String, List<String>> sharedContracts) {
        if (!(node instanceof Map<?, ?> map)) {
            throw new IllegalStateException(REGISTRY_NAME + " graphs[" + index + "] 必须是 YAML 映射");
        }
        rejectUnknownKeys(map, AgentGraphDefinition.class, "graphs[" + index + "]");
        Map<String, Object> normalized = normalizeGraphNode(map, sharedContracts);
        try {
            AgentGraphDefinition def = STRICT_MAPPER.convertValue(normalized, AgentGraphDefinition.class);
            if (def.guardrails() != null && def.guardrails().usesLegacyReserve()) {
                log.warn("图 {} 使用了旧的绝对 finalAuthorReserveMillis 配置，已按预算上限 50% 兼容换算，请迁移至 finalAuthorReserveRatio",
                        def.graphId());
            }
            return def;
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(REGISTRY_NAME + " graphs[" + index
                    + "] 绑定失败：角色卡键名必须是 snake_case（system_prompt/output_key/is_final_author），"
                    + "supervisor 键名必须是 name/system_prompt/instruction/allowed_targets，"
                    + "且不得缺失或多余（" + ex.getMessage() + "）", ex);
        }
    }

    /**
     * 规范化可选字段（guardrails 可选字段、expert 的 execution_group/depends_on）并展开
     * {@code ${contract:<name>}} 共享契约占位符。未在 {@code shared_contracts} 中找到的占位符
     * 保持原样，交由 {@link AgentGraphConfigurationValidator} 在启动期 fail-fast 拒绝。
     */
    private static Map<String, Object> normalizeGraphNode(Map<?, ?> rawGraph,
                                                          Map<String, List<String>> sharedContracts) {
        Map<String, Object> copy = new LinkedHashMap<>();
        rawGraph.forEach((k, v) -> copy.put(String.valueOf(k), v));

        Object supervisorObj = copy.get("supervisor");
        if (supervisorObj instanceof Map<?, ?> rawSupervisor) {
            Map<String, Object> s = new LinkedHashMap<>();
            rawSupervisor.forEach((k, v) -> s.put(String.valueOf(k), v));
            expandPromptField(s, sharedContracts);
            copy.put("supervisor", s);
        }

        Object expertsObj = copy.get("experts");
        if (expertsObj instanceof List<?> rawExperts) {
            List<Object> normalizedExperts = new ArrayList<>(rawExperts.size());
            for (Object item : rawExperts) {
                if (item instanceof Map<?, ?> rawExpert) {
                    Map<String, Object> e = new LinkedHashMap<>();
                    rawExpert.forEach((k, v) -> e.put(String.valueOf(k), v));
                    e.putIfAbsent("execution_group", null);
                    e.putIfAbsent("depends_on", List.of());
                    expandPromptField(e, sharedContracts);
                    normalizedExperts.add(e);
                } else {
                    normalizedExperts.add(item);
                }
            }
            copy.put("experts", normalizedExperts);
        }

        Object guardrailsObj = copy.get("guardrails");
        if (guardrailsObj instanceof Map<?, ?> rawGuardrails) {
            Map<String, Object> g = new LinkedHashMap<>();
            rawGuardrails.forEach((k, v) -> g.put(String.valueOf(k), v));
            g.putIfAbsent("finalAuthorReserveMillis", null);
            g.putIfAbsent("finalAuthorReserveRatio", null);
            g.putIfAbsent("finalAuthorReserveMinMillis", null);
            g.putIfAbsent("finalAuthorReserveMaxMillis", null);
            g.putIfAbsent("maxExpertToolRounds", null);
            copy.put("guardrails", g);
        }
        return copy;
    }

    private static void expandPromptField(Map<String, Object> node,
                                          Map<String, List<String>> sharedContracts) {
        Object promptObj = node.get("system_prompt");
        if (!(promptObj instanceof String prompt) || !prompt.contains("${contract:")) {
            return;
        }
        Matcher matcher = CONTRACT_PLACEHOLDER.matcher(prompt);
        StringBuffer expanded = new StringBuffer(prompt.length());
        while (matcher.find()) {
            String contractName = matcher.group(1);
            List<String> lines = sharedContracts.get(contractName);
            if (lines != null) {
                matcher.appendReplacement(expanded, Matcher.quoteReplacement(String.join("\n", lines)));
            } else {
                // Keep unresolved placeholder intact so AgentGraphConfigurationValidator fails fast.
                matcher.appendReplacement(expanded, Matcher.quoteReplacement(matcher.group(0)));
            }
        }
        matcher.appendTail(expanded);
        node.put("system_prompt", expanded.toString());
    }

    private void rejectUnknownKeys(Map<?, ?> node, Class<?> recordType, String path) {
        Set<String> allowed = declaredKeys(recordType);
        for (Object key : node.keySet()) {
            String name = String.valueOf(key);
            if (!allowed.contains(name)) {
                throw new IllegalStateException(REGISTRY_NAME + " " + path + " 存在未知键 " + name
                        + "（允许的键: " + String.join(", ", allowed) + "）");
            }
        }
        for (RecordComponent component : recordType.getRecordComponents()) {
            String name = declaredKey(recordType, component);
            Object value = node.get(name);
            if (value == null) {
                continue;
            }
            Class<?> componentType = component.getType();
            if (componentType.isRecord() && value instanceof Map<?, ?> nested) {
                rejectUnknownKeys(nested, componentType, path + "." + name);
            } else if (List.class.isAssignableFrom(componentType) && value instanceof List<?> list) {
                Class<?> elementType = listElementType(component);
                if (elementType == null) {
                    continue;
                }
                for (int index = 0; index < list.size(); index++) {
                    if (list.get(index) instanceof Map<?, ?> element) {
                        rejectUnknownKeys(element, elementType, path + "." + name + "[" + index + "]");
                    }
                }
            }
        }
    }

    private static Set<String> declaredKeys(Class<?> recordType) {
        Set<String> keys = new LinkedHashSet<>();
        for (RecordComponent component : recordType.getRecordComponents()) {
            keys.add(declaredKey(recordType, component));
        }
        return keys;
    }

    /**
     * {@code @JsonProperty} 的 {@code @Target} 不含 {@code RECORD_COMPONENT}，所以
     * {@link RecordComponent#getAnnotation} 看不到它；它按 JLS 规则传播到字段与访问器，
     * 这里依次查找三处，任何一处存在即采用。
     */
    private static String declaredKey(Class<?> recordType, RecordComponent component) {
        JsonProperty annotation = component.getAnnotation(JsonProperty.class);
        if (annotation == null) {
            annotation = fieldAnnotation(recordType, component.getName());
        }
        if (annotation == null) {
            annotation = component.getAccessor().getAnnotation(JsonProperty.class);
        }
        return annotation == null || annotation.value().isEmpty() ? component.getName() : annotation.value();
    }

    private static JsonProperty fieldAnnotation(Class<?> recordType, String fieldName) {
        try {
            return recordType.getDeclaredField(fieldName).getAnnotation(JsonProperty.class);
        } catch (NoSuchFieldException ex) {
            return null;
        }
    }

    private static Class<?> listElementType(RecordComponent component) {
        Type genericType = component.getGenericType();
        if (genericType instanceof ParameterizedType parameterized
                && parameterized.getActualTypeArguments()[0] instanceof Class<?> elementType
                && elementType.isRecord()) {
            return elementType;
        }
        return null;
    }
}
