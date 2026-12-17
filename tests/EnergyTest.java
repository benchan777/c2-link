package app.c2link.monitor;
import java.io.*;
import java.math.*;
import java.nio.file.*;
import java.util.*;
class EnergyTest{
 static File dir=new File("tests/out");
 static Series load(File f)throws Exception{return Series.load(f,dir,f.length());}
 static Series make(String... energy)throws Exception{
  File f=new File(dir,"energy.csv");
  try(FileWriter w=new FileWriter(f)){
   w.write(Engine.HEADER);
   int i=0;
   for(String v:energy)w.write("5,2,10,2.5,"+v+",0.002,"+(i++*500)+"\r\n");
   w.write("5,2,10,2.5,200.000000,0.01,200000");
  }
  return load(f);
 }
 public static void main(String[] args)throws Exception{
  Series s=make("0","0.000001","1.000001","1.000001","2.000001","3.999999","4.000000");
  assert s.size==7&&s.wh(0).equals("0.000000 Wh")&&s.share(0).equals("0.00%");
  assert s.wh(1).equals("0.000001 Wh")&&s.share(1).equals("<0.01%");
  s.pick(990);s.zoom(10,.33,.5);
  assert s.wh(s.at).equals("1.000001 Wh")&&s.share(s.at).equals("25.00%");
  s.full();assert s.share(3).equals(s.share(2))&&s.share(4).equals("50.00%");
  assert s.share(5).equals(">99.99%")&&s.share(6).equals("100.00%");
  s=make("0.000000","0.000000");assert s.share(0).equals("—")&&s.share(1).equals("—");
  s=make("","12345.000001","12345.000002");
  assert s.wh(0).equals("—")&&s.share(0).equals("—")&&s.wh(1).equals("12345.000001 Wh")&&s.wh(2).equals("12345.000002 Wh");
  s=make("1.0","3.0");assert s.share(0).equals("33.33%");
  for(String file:args){
   File f=new File(file);s=load(f);
   List<String> rows=Files.readAllLines(f.toPath());assert rows.size()==s.size+1;
   BigDecimal total=new BigDecimal(rows.get(s.size).split(",")[4]);
   for(int i=0;i<s.size;i++){
    String[] row=rows.get(i+1).split(",");
    s.pick(Long.parseLong(row[6]));
    assert s.at==i&&s.wh(i).equals(row[4]+" Wh");
    if(total.signum()!=0){
     String expected=new BigDecimal(row[4]).multiply(new BigDecimal(100)).divide(total,2,RoundingMode.HALF_UP)+"%";
     BigDecimal part=new BigDecimal(row[4]);
     if(part.signum()>0&&expected.equals("0.00%"))expected="<0.01%";
     if(part.compareTo(total)<0&&expected.equals("100.00%"))expected=">99.99%";
     assert s.share(i).equals(expected):i+" "+s.share(i)+" "+expected;
    }
   }
   System.out.println(s.size+" exact Wh and percentage checks passed, total "+s.wh(s.size-1));
  }
  System.out.println("Passed zero, precision, zoom, incomplete row and endpoint tests");
 }
}
