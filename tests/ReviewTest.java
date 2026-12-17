package app.c2link.monitor;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import static app.c2link.monitor.Engine.*;
class ReviewTest{
 public static void main(String[] args)throws Exception{
  Engine e=new Engine();e.start();
  for(int i=0;i<=600;i++)e.accept(new Sample(5,i/100.),i*100);
  Review r=new Review(e);r.select(.5);
  assert r.selected.time==30000&&r.selected.v[2]==15;
  r.zoom(3,.5,.5);assert r.left==20000&&r.span==20000;
  r.select(0);assert r.selected.time==20000;
  r.zoom(20,.5,.5);assert r.span==2000&&r.left==29000;
  r.zoom(.001,.5,.5);assert r.span==60000&&r.left==0;
  for(int i=601;i<=1400;i++)e.accept(new Sample(5,1),i*100);
  r.select(1);assert r.selected.time==60000&&r.selected.v[2]==30;
  assert e.rec.count==1401&&!e.paused&&e.all.elapsed==140000;
  Engine early=new Engine();early.accept(new Sample(9,1),1000);
  Review q=new Review(early);q.zoom(3,.5,.5);q.select(.1);assert q.selected.time==0;
  for(String t:new String[]{"Session","Recording"}){
   File f=new File("tests/out/C2-"+t+"-20261205-134207-012.csv");
   assert Review.name(f).equals(t);
   assert new SimpleDateFormat("yyyyMMddHHmmssSSS",Locale.US).format(Review.start(f)).equals("20261205134207012");
   try(FileWriter w=new FileWriter(f)){
    w.write(HEADER);w.flush();assert Review.summary(f).equals("");
    for(int i=0;i<100;i++)w.write(e.rec.row(e.latest));
    w.write("1,2,3");w.flush();
    assert Review.summary(f).equals("00:02:20   ·   0.36146 Wh"):Review.summary(f);
   }
  }
  System.out.println("Passed review isolation, zoom bounds, sample inspection, history labels and interrupted files.");
 }
}
