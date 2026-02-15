package com.hw1.persistence;

// Add the Persistable annotation definition here
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

// Add the Persistable annotation definition here
@Retention(RetentionPolicy.RUNTIME)
public @interface PrimaryKey {
}