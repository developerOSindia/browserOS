package in.devos.browser;
import java.util.*;

public final class Offline {
    static Set<String> words(String s){
        Set<String> out=new HashSet<>(Arrays.asList(s.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}\\p{M}]+")));
        out.removeAll(Arrays.asList("","a","the","and","is","of","to","for","in","how","what","है","का","के","की","और","क्या","में"));
        return out;
    }
    public static String find(String q,String text,String empty){
        boolean summary=q.equalsIgnoreCase("summary")||q.equals("सारांश");
        Set<String> query=words(q);
        String[] lines=text.split("(?<=[.!?।])\\s+|\\n+");
        Map<String,Integer> freq=new HashMap<>();
        for(String s:lines)for(String w:words(s))freq.put(w,freq.getOrDefault(w,0)+1);
        TreeMap<Double,String> top=new TreeMap<>(Collections.reverseOrder());
        for(int n=0;n<lines.length;n++){
            String s=lines[n].trim();
            if(s.length()<5 || (summary&&s.length()<30))continue;
            Set<String> tokens=words(s);
            double score=0;
            for(String w:tokens)score+=summary?freq.get(w):(query.contains(w)?1:0);
            if(score>0)top.put(score/Math.sqrt(10+tokens.size())-n*1e-8,s.substring(0,Math.min(500,s.length())));
        }
        Set<String> answer=new LinkedHashSet<>();
        for(String line:top.values()){answer.add(line);if(answer.size()==3)break;}
        return answer.isEmpty()?empty:String.join("\n\n",answer);
    }
}
