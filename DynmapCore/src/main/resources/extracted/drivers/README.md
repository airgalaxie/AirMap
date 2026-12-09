# JDBC Drivers

Place optional JDBC driver JARs in this directory when using SQL storage.

Examples:
- MySQL: `mysql-connector-j.jar`
- MariaDB: `mariadb-java-client-<version>.jar`

Set `storage/driver-jar` in `configuration.yaml`.

```yaml
storage:
  driver-jar: "drivers/mariadb-java-client-<version>.jar"
```

The configured filename must match the JAR placed in the data folder.
Dependency versions used by the build are defined in
`gradle/libs.versions.toml` at the repository root.
