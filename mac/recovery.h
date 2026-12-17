#pragma once
static int quality(int r){
 if(r>0||r< -127)return 0;
 return r>=-60?4:r>=-70?3:r>=-80?2:1;
}
static double backoff(int failures){
 return failures<=1?0.5:failures==2?1:failures==3?2:failures==4?4:8;
}
static int silence(double elapsed){return elapsed>=8?2:elapsed>1.5?1:0;}
static int retryAllowed(int verified,int failures){return verified||failures<=3;}
