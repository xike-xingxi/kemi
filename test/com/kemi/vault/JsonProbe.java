package com.kemi.vault;
public class JsonProbe {
    public static void main(String[] a) {
        try {
            new org.json.JSONObject();
            System.out.println("org.json 可用");
        } catch (Throwable t) {
            System.out.println("org.json 不可用: " + t);
        }
    }
}
