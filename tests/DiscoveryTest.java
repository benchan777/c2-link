package app.c2link.monitor;
class DiscoveryTest {
    public static void main(String[] args) {
        assert MeterDiscovery.rank("C2C615U",false,false)==0;
        assert MeterDiscovery.rank("AC2",false,false)==0;
        assert MeterDiscovery.rank("Alientek C2 K",false,false)==2;
        assert MeterDiscovery.rank("c2 pro",true,false)==2;
        assert MeterDiscovery.rank(null,true,false)==1;
        assert MeterDiscovery.rank(null,false,true)==3;
    }
}
