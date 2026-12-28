using System;
using System.Runtime.InteropServices;

namespace LanPad
{
    // PadClient serializes all calls on one worker. A mask describes the complete
    // remote state, so we release only buttons pressed through this receiver.
    internal sealed class MouseOutput
    {
        [StructLayout(LayoutKind.Sequential)]
        internal struct MouseInput
        {
            public int dx, dy, data;
            public uint flags, time;
            public UIntPtr extra;
        }
        [StructLayout(LayoutKind.Sequential)]
        internal struct Input
        {
            public uint type;
            public MouseInput mouse;
        }
        [DllImport("user32.dll", SetLastError = true)]
        static extern uint SendInput(uint count, ref Input input, int size);
        static readonly int size = Marshal.SizeOf(typeof(Input));
        static readonly uint[] down = { 2, 8, 32 }, up = { 4, 16, 64 };
        readonly Func<Input, bool> output;
        int mask;

        public MouseOutput() : this(input => SendInput(1, ref input, size) == 1) {}
        internal MouseOutput(Func<Input, bool> send) { output = send; }

        bool Emit(uint flags, int x, int y, int data)
        {
            Input i = new Input();
            i.mouse.dx = x;
            i.mouse.dy = y;
            i.mouse.flags = flags;
            i.mouse.data = data;
            return output(i);
        }
        public void Move(int x, int y) { Emit(1, x, y, 0); }
        public void Scroll(int vertical, int horizontal)
        {
            if (vertical != 0) Emit(0x800, 0, 0, vertical * 120);
            if (horizontal != 0) Emit(0x1000, 0, 0, horizontal * 120);
        }
        public void Buttons(int next)
        {
            for (int n = 0; n < 3; n++)
            {
                int bit = 1 << n;
                if (((mask ^ next) & bit) == 0) continue;
                if (Emit((next & bit) != 0 ? down[n] : up[n], 0, 0, 0)) mask ^= bit;
            }
        }
    }
}
