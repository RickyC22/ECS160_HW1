package com.hw1.persistence;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javassist.util.proxy.MethodHandler;
import javassist.util.proxy.ProxyFactory;

public class SQLiteDB {
    private Connection connection;
    private SQLiteDBHelper dbHelper;
    
    public SQLiteDB(String dbPath) throws SQLException {
        this.connection = DriverManager.getConnection("jdbc:sqlite:" + dbPath);
        this.dbHelper = new SQLiteDBHelper(this.connection);
    }
    
    public void createTable(Class<?> clazz) throws SQLException {
        
        StringBuilder sql = new StringBuilder("CREATE TABLE IF NOT EXISTS ");
        sql.append(clazz.getSimpleName()).append(" (");
        
        Field[] fields = clazz.getDeclaredFields();
        List<Field> persistableFields = new ArrayList<>();
        
        // Only include fields marked with @Persistable annotation
        for (Field field : fields) {
            if (field.isAnnotationPresent(Persistable.class)) {
                persistableFields.add(field);
            }
        }
        
        for (int i = 0; i < persistableFields.size(); i++) {
            Field field = persistableFields.get(i);
            String fieldName = dbHelper.camelToSnakeCase(field.getName());
            String sqlType = dbHelper.getSQLType(field.getType());
            
            sql.append(fieldName).append(" ").append(sqlType);
            
            // Check if field is marked as PrimaryKey
            if (field.isAnnotationPresent(PrimaryKey.class)) {
                sql.append(" PRIMARY KEY");
            }
            
            if (i < persistableFields.size() - 1) {
                sql.append(", ");
            }
        }
        
        sql.append(")");
        
        try (Statement stmt = connection.createStatement()) {
            stmt.execute(sql.toString());
        }
    }
    

    public void droptTable(Class<?> clazz) throws SQLException {
        String sql = "DROP TABLE IF EXISTS " + clazz.getSimpleName();
        
        try (Statement stmt = connection.createStatement()) {
            stmt.execute(sql);
        }
    }   
    
    /**
     * Insert the given object into the database using reflection.
     * Only fields annotated with @Persistable should be stored.
     * Check the handout for more details.
     */
    public void insertRow(Object obj) throws SQLException, IllegalAccessException {

        Class<?> c = obj.getClass();

        String table_name = c.getSimpleName();
        StringBuilder sql = new StringBuilder("INSERT INTO ").append(table_name).append(" (");

        Field[] fields = c.getDeclaredFields();
        List<Field> persistableFields = new ArrayList<>();

        for (Field f : fields) {
            if (f.isAnnotationPresent(Persistable.class)) {
                f.setAccessible(true);
                persistableFields.add(f);
            }
        }

        for (int i = 0; i < persistableFields.size(); i++) {
            sql.append(dbHelper.camelToSnakeCase(persistableFields.get(i).getName()));
            if (i < persistableFields.size() - 1) sql.append(", ");
        }
        sql.append(") VALUES (");
        for (int i = 0; i < persistableFields.size(); i++) {
            sql.append("?");
            if (i < persistableFields.size() - 1) sql.append(", ");
        }
        sql.append(")");

        try (PreparedStatement pstmt = connection.prepareStatement(sql.toString())) {
            for (int i = 0; i < persistableFields.size(); i++) {
                Field f = persistableFields.get(i);
                Object value = f.get(obj);

                if (f.getType() == int.class) {
                    pstmt.setInt(i + 1, (int) value);
                } else if (f.getType() == String.class) {
                    pstmt.setString(i + 1, (String) value);
                } else if (f.getType() == byte[].class) {
                    pstmt.setBytes(i + 1, (byte[]) value);
                }
            }
            pstmt.executeUpdate();
        }

    }

    /**
     * Load a row from the database using reflection.
     * The object passed in should have its primary key field populated.
     * This method will load the other persistable fields from the database
     * and return a proxy object that lazy-loads fields annotated with @RemoteLazyLoad.
     * Check the handout for more details. 
     * 
     */
    public <T> T loadRow(T obj) throws SQLException, IllegalAccessException {

        Class<?> clazz = obj.getClass();
        String tableName = clazz.getSimpleName();

        Field primaryKeyField = null;
        for (Field f : clazz.getDeclaredFields()) {
            if (f.isAnnotationPresent(PrimaryKey.class)) {
                f.setAccessible(true);
                primaryKeyField = f;
                break;
            }
        }
        if (primaryKeyField == null)
            throw new RuntimeException("No primary key field found");

        Object primaryKeyValue = primaryKeyField.get(obj);
        String pkColumn = dbHelper.camelToSnakeCase(primaryKeyField.getName());

        String sql = "SELECT * FROM " + tableName + " WHERE " + pkColumn + " = ?";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            if (primaryKeyField.getType() == int.class) {
                pstmt.setInt(1, (int) primaryKeyValue);
            } else if (primaryKeyField.getType() == String.class) {
                pstmt.setString(1, (String) primaryKeyValue);
            } else {
                throw new RuntimeException("Unsupported primary key type");
            }

            ResultSet rs = pstmt.executeQuery();
            if (!rs.next()) return null;

            List<Field> persistableFields = new ArrayList<>();
            Set<Field> lazyFields = new HashSet<>();
            for (Field f : clazz.getDeclaredFields()) {
                if (f.isAnnotationPresent(Persistable.class)) {
                    f.setAccessible(true);
                    persistableFields.add(f);
                    if (f.isAnnotationPresent(RemoteLazyLoad.class)) {
                        lazyFields.add(f);
                    }
                }
            }

            for (Field f : persistableFields) {
                String colName = dbHelper.camelToSnakeCase(f.getName());

                if (f.getType() == int.class) {
                    f.set(obj, rs.getInt(colName));
                }
                else if (f.getType() == String.class) {
                    f.set(obj, rs.getString(colName));
                }
                else if (f.getType() == byte[].class) {
                    f.set(obj, rs.getBytes(colName));
                }
            }

            if (!lazyFields.isEmpty()) {
                ProxyFactory factory = new ProxyFactory();
                factory.setSuperclass(clazz);
                Object proxy = factory.createClass().getDeclaredConstructor().newInstance();

                for (Field f : persistableFields) {
                    f.set(proxy, f.get(obj));
                }

                ((javassist.util.proxy.Proxy) proxy).setHandler((MethodHandler) (self, method, proceed, args) -> {
                    String methodName = method.getName();

                    // Intercept getter for lazy field
                    for (Field lazyField : lazyFields) {
                        String getter = "get" + Character.toUpperCase(lazyField.getName().charAt(0)) + lazyField.getName().substring(1);
                        if (methodName.equals(getter)) {
                            Object val = lazyField.get(self);

                            if (val instanceof byte[]) {
                                byte[] raw = (byte[]) val;

                                String urlStr = new String(raw);

                                byte[] remoteBytes = dbHelper.fetchContentFromUrl(urlStr);

                                lazyField.set(self, remoteBytes);
                                return remoteBytes;
                            }
                        }
                    }
                    return proceed.invoke(self, args);
                });

                return (T) proxy;
            }

            return obj;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
    
    
    public Connection getConnection() {
        return connection;
    }
    
    public void close() throws SQLException {
        if (connection != null && !connection.isClosed()) {
            connection.close();
        }
    }
}


