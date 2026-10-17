import com.utn.socialnotifications.chat.moderation.dto.LexicalFilterResult;
import com.utn.socialnotifications.chat.moderation.model.ModerationDictionaryTerm;
import com.utn.socialnotifications.chat.moderation.model.TermCategory;
import com.utn.socialnotifications.chat.moderation.repository.ModerationDictionaryRepository;
import com.utn.socialnotifications.chat.moderation.service.LexicalFilterServiceImpl;
import com.utn.socialnotifications.chat.moderation.service.TextNormalizationServiceImpl;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Prueba cruzada del diccionario de chat (contrato D-9) con el codigo REAL de chat, no con una replica.
 *  Aplica en orden las migraciones del diccionario (INSERT ON CONFLICT DO NOTHING, UPDATE ... WHERE term IN,
 *  DELETE ... WHERE term IN), vuelca el diccionario resultante y corre el normalizador y el filtro lexico de
 *  chat sobre el corpus compartido y sobre una lista de mensajes de prueba. Se usa desde correr.sh.
 *  args: dirSalida calibration.jsonl golden.jsonl probes.txt migracion1.sql [migracion2.sql ...] */
public class PruebaCruzadaDiccionario {
    static final Pattern ROW = Pattern.compile("\\(gen_random_uuid\\(\\),\\s*'((?:[^']|'')*)',\\s*'(EXPLICIT|SUSPECT)',\\s*(true|false)");
    static final Pattern UPDATE = Pattern.compile("UPDATE\\s+chat_moderation_dictionary\\s+SET\\s+category\\s*=\\s*'(EXPLICIT|SUSPECT)'[^;]*?WHERE\\s+term\\s+IN\\s*\\(([^;]*?)\\)\\s*;", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    static final Pattern DELETE = Pattern.compile("DELETE\\s+FROM\\s+chat_moderation_dictionary[^;]*?term\\s+IN\\s*\\(([^;]*?)\\)\\s*;", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    static final Pattern INSERT = Pattern.compile("INSERT\\s+INTO\\s+chat_moderation_dictionary.*?;", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    static final Pattern LIT = Pattern.compile("'((?:[^']|'')*)'");

    public static void main(String[] a) throws Exception {
        Path out = Path.of(a[0]);
        Map<String, ModerationDictionaryTerm> dict = new LinkedHashMap<>();
        for (int i = 4; i < a.length; i++) apply(dict, Files.readString(Path.of(a[i])));

        List<ModerationDictionaryTerm> terms = new ArrayList<>(dict.values());
        ModerationDictionaryRepository repo = (ModerationDictionaryRepository) Proxy.newProxyInstance(
                PruebaCruzadaDiccionario.class.getClassLoader(), new Class<?>[]{ModerationDictionaryRepository.class},
                (p, m, args) -> {
                    if (m.getName().equals("findAll") && (args == null || args.length == 0)) return terms;
                    throw new UnsupportedOperationException(m.getName());
                });
        TextNormalizationServiceImpl norm = new TextNormalizationServiceImpl();
        LexicalFilterServiceImpl filter = new LexicalFilterServiceImpl(repo, norm);
        filter.init();

        StringBuilder d = new StringBuilder("term\tcategory\tis_regex\n");
        for (ModerationDictionaryTerm t : terms) d.append(t.getTerm()).append('\t').append(t.getCategory()).append('\t').append(t.isRegex()).append('\n');
        Files.writeString(out.resolve("dictionary.tsv"), d, StandardCharsets.UTF_8);

        StringBuilder r = new StringBuilder("set\tid\texpected_block\texpected_severity\tcategory\tdict_status\tmatched\tnormalized\tcandidate\n");
        for (int i = 1; i <= 2; i++) {
            String set = i == 1 ? "calibration" : "golden";
            for (String line : Files.readAllLines(Path.of(a[i]), StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                row(r, set, str(line, "id"), raw(line, "expected_block"), str(line, "expected_severity"), str(line, "category"), str(line, "candidate"), norm, filter);
            }
        }
        int n = 0;
        for (String line : Files.readAllLines(Path.of(a[3]), StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] f = line.split("\\|", 2);
            if (f.length < 2) throw new IllegalArgumentException("probes.txt: falta 'tipo | mensaje' en: " + line);
            row(r, "probe", "p-" + (++n), "", "", f[0].trim(), f[1].trim(), norm, filter);
        }
        Files.writeString(out.resolve("result.tsv"), r, StandardCharsets.UTF_8);
        System.out.println("terms=" + terms.size()
                + " explicit=" + terms.stream().filter(t -> t.getCategory() == TermCategory.EXPLICIT).count()
                + " suspect=" + terms.stream().filter(t -> t.getCategory() == TermCategory.SUSPECT).count()
                + " regex=" + terms.stream().filter(ModerationDictionaryTerm::isRegex).count());
    }

    static void row(StringBuilder r, String set, String id, String block, String sev, String cat, String cand,
                    TextNormalizationServiceImpl norm, LexicalFilterServiceImpl filter) {
        String n = norm.normalize(cand);
        LexicalFilterResult res = n.isBlank() ? LexicalFilterResult.allowed() : filter.scanText(n);
        r.append(set).append('\t').append(id).append('\t').append(block).append('\t').append(sev).append('\t').append(cat)
         .append('\t').append(res.status()).append('\t').append(res.matchedTerm() == null ? "" : res.matchedTerm())
         .append('\t').append(n).append('\t').append(cand.replace('\t', ' ')).append('\n');
    }

    /** Applies the statements of one migration in file order. */
    static void apply(Map<String, ModerationDictionaryTerm> dict, String sql) {
        List<int[]> spans = new ArrayList<>();
        List<Runnable> ops = new ArrayList<>();
        Matcher u = UPDATE.matcher(sql);
        while (u.find()) {
            String cat = u.group(1).toUpperCase(); String list = u.group(2);
            spans.add(new int[]{u.start()}); ops.add(() -> {
                Matcher l = LIT.matcher(list);
                while (l.find()) { ModerationDictionaryTerm t = dict.get(l.group(1).replace("''", "'")); if (t != null) t.setCategory(TermCategory.valueOf(cat)); }
            });
        }
        Matcher del = DELETE.matcher(sql);
        while (del.find()) {
            String list = del.group(1);
            spans.add(new int[]{del.start()}); ops.add(() -> {
                Matcher l = LIT.matcher(list);
                while (l.find()) dict.remove(l.group(1).replace("''", "'"));
            });
        }
        Matcher ins = INSERT.matcher(sql);
        while (ins.find()) {
            String stmt = ins.group();
            spans.add(new int[]{ins.start()}); ops.add(() -> {
                Matcher m = ROW.matcher(stmt);
                while (m.find()) {
                    String term = m.group(1).replace("''", "'");
                    dict.putIfAbsent(term, ModerationDictionaryTerm.builder().termId(UUID.randomUUID()).term(term)
                            .category(TermCategory.valueOf(m.group(2))).isRegex(Boolean.parseBoolean(m.group(3))).build());
                }
            });
        }
        Integer[] idx = new Integer[ops.size()];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        Arrays.sort(idx, Comparator.comparingInt(i -> spans.get(i)[0]));
        for (Integer i : idx) ops.get(i).run();
    }

    static String str(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        return m.find() ? unescape(m.group(1)) : "";
    }

    static String raw(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(true|false|null)").matcher(json);
        return m.find() ? m.group(1) : "";
    }

    static String unescape(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\') { b.append(c); continue; }
            char n = s.charAt(++i);
            switch (n) {
                case 'n' -> b.append('\n'); case 't' -> b.append('\t'); case 'u' -> { b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; }
                default -> b.append(n);
            }
        }
        return b.toString();
    }
}
