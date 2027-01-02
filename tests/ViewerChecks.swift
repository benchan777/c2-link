import Foundation

@main struct ViewerChecks {
    static func main() throws {
        precondition(CSVIntent.drop(option:false,shift:false) == .preview)
        precondition(CSVIntent.drop(option:true,shift:false) == .save)
        precondition(CSVIntent.drop(option:false,shift:true) == .saveAndOpen)
        precondition(CSVIntent.drop(option:true,shift:true) == .saveAndOpen)
        precondition(CSVIntent.accepts(URL(fileURLWithPath:"/recording.CSV")))
        precondition(!CSVIntent.accepts(URL(fileURLWithPath:"/other.txt")))
        precondition(!CSVIntent.accepts(URL(string:"https://example.org/data.csv")!))
        precondition(comparisonTime(elapsed:0,first:400,last:400)==400)
        precondition(comparisonTime(elapsed:100,first:400,last:500)==500)
        precondition(comparisonTime(elapsed:101,first:400,last:500)==nil)
        precondition(comparisonTime(elapsed:101,first:1000,last:2000)==1101)
        precondition(comparisonTime(elapsed:-1,first:0,last:20)==nil)
        precondition(comparisonTick(614100,step:614100)=="10:14")
        precondition(comparisonTick(3599999,step:1000)=="1:00:00")
        precondition(comparisonTick(614100,step:250)=="10:14.100")
        precondition(deltaSign(-1)=="−" && deltaSign(1)=="+" && deltaSign(0)=="")
        let samples=[-0.1,0,0.15,0.15,0.82,1]
        func adjacent(_ f:Double,_ forward:Bool)->Double?{
            adjacentCoordinate(count:samples.count,position:f,forward:forward){samples[$0]}
        }
        precondition(adjacent(0,false)==nil && adjacent(1,true)==nil)
        precondition(adjacent(0.15,true)==0.82 && adjacent(0.15,false)==0)
        precondition(adjacent(0.25,false)==0.15 && adjacent(0.25,true)==0.82)
        let area=CGSize(width:1200,height:500),tip=CGSize(width:400,height:200)
        let clear=comparisonTipOrigin(plot:area,box:tip,cursor:560,ends:[640],points:[CGPoint(x:250,y:60)])
        precondition(clear.x+tip.width<560 && clear.y>60)
        let compact=comparisonTipOrigin(plot:tip,box:tip,cursor:120,ends:[120],points:[])
        precondition(compact == .zero)
        let normalized=ComparisonTimeline(start:500,end:2500,scale:2000)
        let elapsed=ComparisonTimeline(start:500,end:2500,scale:4000)
        precondition(normalized.time(0.5)==1500 && normalized.time(1)==2500)
        precondition(elapsed.time(0.5)==2500 && elapsed.time(0.6)==nil)
        precondition(comparisonPercent(0,1)==nil && comparisonPercent(.nan,1)==nil)
        precondition(comparisonPercent(40,30) == -25 && comparisonPercent(-10,-5)==50)
        let zoom=ComparisonWindow().zoom(0.5,anchor:0.75,minimum:0.01)
        precondition(zoom.span==0.5 && zoom.left==0.375)
        precondition(zoom.zoom(3,anchor:0.2,minimum:0.01)==ComparisonWindow())
        precondition(ComparisonWindow(1,0.25).left==0.75)
        precondition(ComparisonWindow(-1,0.25).left==0)
        let header=Data("time,power\r\n".utf8)
        var csv=ViewerCSV(header)
        var expected=header
        for index in 0..<10000 {
            let bytes=Data("\(index),\(index%20)\r\n".utf8)
            let previous=csv
            csv=csv.appending(bytes)
            if index%200==0 {precondition(previous.data==expected)}
            expected.append(bytes)
            precondition(csv.count==expected.count && csv.header==header)
        }
        precondition(csv.data==expected)
        let big=Data(repeating:1,count:300000)
        precondition(csv.appending(big).data==expected+big)
        precondition(ViewerCSV(Data()).header==nil)
        let position=ViewerPosition(start:100,left:110,span:50,following:false)
        let restored=try JSONDecoder().decode(ViewerPosition.self,from:JSONEncoder().encode(position))
        precondition(restored==position && restored.fits(100,60))
        precondition(!restored.fits(100,59) && !restored.fits(99,100))
        precondition(!ViewerPosition(start:0,left:0,span:0,following:false).fits(0,10))
        let plot = CGSize(width: 800, height: 400), box = CGSize(width: 250, height: 120)
        for x in 0...800 {
            let cursor = CGFloat(x)
            let origin = tooltipOrigin(plot: plot, box: box, cursor: cursor)
            precondition(origin.y == 10)
            precondition(origin.x == (x <= 400 ? cursor + 12 : cursor - 262))
        }
        precondition(tooltipOrigin(plot: box, box: box, cursor: 0) == .zero)
        precondition(tooltipOrigin(plot: CGSize(width: 270, height: 125), box: box, cursor: 134) == CGPoint(x: 20, y: 5))
        print("10,000 incremental CSV updates, immutable exports and window restoration bounds passed")
    }
}
