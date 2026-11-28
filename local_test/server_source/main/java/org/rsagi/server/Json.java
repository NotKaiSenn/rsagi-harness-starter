package org.rsagi.server;
import java.util.*;

/** Output-only JSON; the control channel accepts bounded, duplicate-free form fields. */
final class Json {
    static String encode(Object value){
        if(value==null)return "null";
        if(value instanceof UUID)return encode(value.toString());
        if(value instanceof String s){
            StringBuilder b=new StringBuilder("\"");
            for(int i=0;i<s.length();i++){
                char c=s.charAt(i);
                if(c=='"'||c=='\\')b.append('\\').append(c);
                else if(c<32)b.append(String.format("\\u%04x",(int)c));else b.append(c);
            }return b.append('"').toString();
        }
        if(value instanceof Boolean)return value.toString();
        if(value instanceof Number n){if(!Double.isFinite(n.doubleValue()))throw new IllegalArgumentException("Non-finite JSON");return n.toString();}
        if(value instanceof Map<?,?> map){
            List<String> fields=new ArrayList<>();for(var e:map.entrySet())fields.add(encode(e.getKey().toString())+":"+encode(e.getValue()));
            return "{"+String.join(",",fields)+"}";
        }
        if(value instanceof Collection<?> values)return "["+String.join(",",values.stream().map(Json::encode).toList())+"]";
        throw new IllegalArgumentException("Unsupported JSON value: "+value.getClass().getName());
    }
}
