package com.example.astra;

public final class ShakeRangeChecks {
    static int count;
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("Shake range " + count);
        count++;
    }
    static void valid(ShakeTimeline s) {
        check(s.start>=s.low && s.end<=s.high && s.length()>=500 && s.length()<=5000);
    }
    public static void main(String[] args) {
        check(ShakeTimeline.follow(100,599,100,500)==null);
        check(ShakeTimeline.place(100,600,600).length()==500);
        check(ShakeTimeline.place(10,2010,50).length()==1000);
        check(ShakeTimeline.place(100,2000,1234).length()==766);
        check(ShakeTimeline.place(100,2000,2000).start==1500);
        check(ShakeTimeline.follow(3000,13000,4200,2000).start==4200);
        check(ShakeTimeline.follow(3000,13000,2200,2000).length()==1200);
        check(ShakeTimeline.follow(3000,4100,3900,2000).start==3600);
        for(int n:new int[]{500,501,930,999,1000,2000,5000,5001,35000}) {
            ShakeTimeline s=ShakeTimeline.place(100,100+n,300);
            for(int t=-700;t<n+1000;t+=13) {
                s.duration(t);valid(s);
                check(s.length()==Math.max(500,Math.min(Math.min(t,5000),n)));
                int len=s.length(); s.move(t); valid(s); check(s.length()==len);
                int end=s.end;s.left(t-7000);valid(s);check(end==s.end);
                int start=s.start;s.right(t+7200);valid(s);check(s.start==start);
            }
        }
        System.out.println("Shake range, move and trim checks passed: "+count);
    }
}
