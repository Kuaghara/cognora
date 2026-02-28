import java.sql.*;
import java.util.*;

public class DbInspector {
    private static final List<String> CORE = Arrays.asList(
        "users",
        "problem_records",
        "recite_records",
        "wrong_book",
        "knowledge_tags",
        "recommendations",
        "study_reports"
    );

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.out.println("USAGE: DbInspector <jdbcUrl> <user> <password>");
            return;
        }
        String url = args[0];
        String user = args[1];
        String pwd = args[2];

        try (Connection conn = DriverManager.getConnection(url, user, pwd)) {
            System.out.println("CONNECTED_URL=" + url);
            System.out.println("CONNECTED_USER=" + user);

            String currentDb = "";
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT DATABASE()")) {
                if (rs.next()) currentDb = rs.getString(1);
            }
            System.out.println("CURRENT_DB=" + currentDb);

            List<String> dbs = new ArrayList<>();
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SHOW DATABASES")) {
                while (rs.next()) dbs.add(rs.getString(1));
            }

            System.out.println("\n=== DATABASE_TABLE_COUNTS ===");
            String tableCountSql = "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=? AND table_type='BASE TABLE'";
            try (PreparedStatement ps = conn.prepareStatement(tableCountSql)) {
                for (String db : dbs) {
                    ps.setString(1, db);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        int c = rs.getInt(1);
                        System.out.println(db + "|tables=" + c);
                    }
                }
            }

            System.out.println("\n=== APP_DB_CANDIDATES ===");
            List<String> candidates = new ArrayList<>();
            String coreTableHitSql = "SELECT table_name FROM information_schema.tables WHERE table_schema=? AND table_name=?";
            try (PreparedStatement ps = conn.prepareStatement(coreTableHitSql)) {
                for (String db : dbs) {
                    int hit = 0;
                    for (String t : CORE) {
                        ps.setString(1, db);
                        ps.setString(2, t);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) hit++;
                        }
                    }
                    if (hit >= 3) {
                        candidates.add(db);
                        System.out.println(db + "|core_table_hits=" + hit + "/" + CORE.size());
                    }
                }
            }

            System.out.println("\n=== APP_DB_ROW_STATS ===");
            for (String db : candidates) {
                System.out.println("DB=" + db);
                long total = 0L;
                for (String t : CORE) {
                    if (!tableExists(conn, db, t)) continue;
                    long cnt = countRows(conn, db, t);
                    total += cnt;
                    System.out.println("  " + t + "=" + cnt);
                }
                System.out.println("  total_core_rows=" + total);
            }

            System.out.println("\n=== CORE_TABLE_COLUMN_COUNTS ===");
            for (String db : candidates) {
                System.out.println("DB=" + db);
                for (String t : CORE) {
                    if (!tableExists(conn, db, t)) continue;
                    int cc = countColumns(conn, db, t);
                    System.out.println("  " + t + "|columns=" + cc);
                }
            }
        }
    }

    private static boolean tableExists(Connection conn, String db, String table) throws SQLException {
        String sql = "SELECT 1 FROM information_schema.tables WHERE table_schema=? AND table_name=? LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, db);
            ps.setString(2, table);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static long countRows(Connection conn, String db, String table) throws SQLException {
        String sql = "SELECT COUNT(*) FROM `" + db.replace("`", "``") + "`.`" + table.replace("`", "``") + "`";
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static int countColumns(Connection conn, String db, String table) throws SQLException {
        String sql = "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=? AND table_name=?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, db);
            ps.setString(2, table);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }
}
