import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * Creates each service's database on a local PostgreSQL server when it is missing, and leaves existing
 * ones alone. Tables are not made here: each service's Flyway migrations make them when it starts.
 *
 *   java -cp postgresql.jar scripts/local/CreateLocalDatabases.java jdbc:postgresql://localhost:5432 postgres identity_db ...
 *
 * The password comes from the SELAM_PG_PASSWORD environment variable, so it never shows in a process list.
 */
public class CreateLocalDatabases {
    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("usage: CreateLocalDatabases <jdbc:postgresql://host:port> <user> <database>...");
            System.exit(2);
        }
        String password = System.getenv("SELAM_PG_PASSWORD");
        try (Connection c = DriverManager.getConnection(args[0] + "/postgres", args[1], password == null ? "" : password)) {
            System.out.println("connected to " + c.getMetaData().getDatabaseProductName() + " "
                    + c.getMetaData().getDatabaseProductVersion() + " as " + args[1]);
            for (int i = 2; i < args.length; i++) {
                String db = args[i];
                if (!db.matches("[a-z][a-z0-9_]*")) throw new IllegalArgumentException("not a database name: " + db);
                boolean exists;
                try (PreparedStatement q = c.prepareStatement("SELECT 1 FROM pg_database WHERE datname = ?")) {
                    q.setString(1, db);
                    try (ResultSet r = q.executeQuery()) { exists = r.next(); }
                }
                if (exists) {
                    System.out.println("  " + db + " already there");
                } else {
                    try (Statement s = c.createStatement()) { s.execute("CREATE DATABASE " + db); }
                    System.out.println("  " + db + " created");
                }
            }
        }
    }
}
