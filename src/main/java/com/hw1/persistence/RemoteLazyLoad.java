package com.hw1.persistence;

// Add the RemoteLazyLoad annotation definition here
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

// Add the Persistable annotation definition here
@Retention(RetentionPolicy.RUNTIME)
public @interface RemoteLazyLoad {

}