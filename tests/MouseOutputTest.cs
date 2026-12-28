using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using LanPad;

class MouseOutputTest
{
    static void Assert(bool value) { if (!value) throw new Exception("Input mismatch"); }
    public static void Main()
    {
        Assert(Marshal.SizeOf(typeof(MouseOutput.Input)) == (IntPtr.Size == 8 ? 40 : 28));
        var items = new Queue<MouseOutput.Input>();
        var m = new MouseOutput(input => { items.Enqueue(input); return true; });
        m.Move(-1, 10);
        var first = items.Dequeue();
        Assert(first.type == 0 && first.mouse.dx == -1 && first.mouse.dy == 10 && first.mouse.flags == 1);
        m.Scroll(2, -1);
        var y = items.Dequeue().mouse;
        var x = items.Dequeue().mouse;
        Assert(y.data == 240 && y.flags == 0x800 && x.data == -120 && x.flags == 0x1000);
        m.Buttons(0); m.Buttons(1); m.Buttons(1); m.Buttons(3);
        m.Buttons(2); m.Buttons(6); m.Buttons(0); m.Buttons(0);
        foreach (uint code in new uint[] {2, 8, 4, 32, 16, 64}) Assert(items.Dequeue().mouse.flags == code);
        Assert(items.Count == 0);
        int attempts = 0;
        var blocked = new MouseOutput(input => { attempts++; return attempts != 2; });
        blocked.Buttons(1); blocked.Buttons(0); blocked.Buttons(0); blocked.Buttons(0);
        Assert(attempts == 3);
        Console.WriteLine("PASS: Win32 INPUT layout, relative motion, wheel directions, held buttons and releases (mock output).");
    }
}
