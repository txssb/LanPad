using System;
using System.Threading;
using LanPad;

// Test the real receiver's TLS and event path without injecting input during setup.
internal class UsbSetup
{
    static int Main(string[] args)
    {
        using (var client = new PadClient())
        using (var done = new ManualResetEvent(false))
        {
            int moves=0, scrolls=0, buttons=0;
            client.Move += (x,y) => Interlocked.Increment(ref moves);
            client.Scroll += (v,h) => Interlocked.Increment(ref scrolls);
            client.Buttons += mask => { if(mask!=0) Interlocked.Increment(ref buttons); };
            bool ok=false;
            client.Status += (s,d) => {
                if (s=="connected") {
                    ok=true;
                    Console.WriteLine("Paired over Wi-Fi with " + d);
                    done.Set();
                } else if (s=="error") {
                    Console.Error.WriteLine(d);
                    done.Set();
                }
            };
            try { client.Enroll(Console.ReadLine() ?? ""); }
            catch (Exception e) { Console.Error.WriteLine(e.Message); return 1; }
            if (!done.WaitOne(19000) || !ok) return 2;
            if (args.Length==1 && args[0]=="--verify") {
                Thread.Sleep(12000);
                Console.WriteLine("Touch events: motion={0}, wheel={1}, presses={2}",moves,scrolls,buttons);
            }
            return 0;
        }
    }
}
