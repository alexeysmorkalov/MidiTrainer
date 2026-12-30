#include "pico/stdlib.h"
#include "hardware/pio.h"
#include "hardware/pio_instructions.h"
#include "hardware/clocks.h"
#include "tusb.h"

#if !defined(TUD_OPT_RHPORT) || TUD_OPT_RHPORT != 0 || !CFG_TUD_ENABLED
#error "TinyUSB must initialize RP2040 USB device port 0"
#endif

// One GRB pixel, 10 PIO cycles per bit. Both branches end low.
static void pixel_init(void) {
    const uint16_t code[] = {
        pio_encode_out(pio_x, 1) | pio_encode_sideset(1,0) | pio_encode_delay(2),
        pio_encode_jmp_not_x(3) | pio_encode_sideset(1,1) | pio_encode_delay(2),
        pio_encode_jmp(0) | pio_encode_sideset(1,1) | pio_encode_delay(3),
        pio_encode_nop() | pio_encode_sideset(1,0) | pio_encode_delay(3)
    };
    const struct pio_program program = {code,4,-1};
    uint offset = pio_add_program(pio0,&program);
    uint pin = PICO_DEFAULT_WS2812_PIN;
    pio_sm_config c = pio_get_default_sm_config();
    sm_config_set_wrap(&c,offset,offset+3);
    sm_config_set_sideset(&c,1,false,false);
    sm_config_set_sideset_pins(&c,pin);
    sm_config_set_out_shift(&c,false,true,24);
    sm_config_set_clkdiv(&c,clock_get_hz(clk_sys)/8000000.f);
    pio_gpio_init(pio0,pin);
    pio_sm_set_consecutive_pindirs(pio0,0,pin,1,true);
    pio_sm_init(pio0,0,offset,&c);
    pio_sm_set_enabled(pio0,0,true);
}
int main(void) {
    pixel_init();
    tusb_init();
    uint8_t packet[4];
    bool pending = false;
    uint32_t last = 0, color = ~0u;
    bool seen = false;
    for (;;) {
        tud_task();
        bool ready = tud_midi_mounted();
        if (!ready) pending = seen = false;
        else {
            if (!pending) pending = tud_midi_packet_read(packet);
            if (pending && tud_midi_packet_write(packet)) {
                pending = false;
                last = time_us_32();
                seen = true;
            }
        }
        uint32_t now = time_us_32();
        if (now-last > 350000u) seen = false;
        uint32_t next = seen ? 0x12000000u : ready ? 0x00000800u :
                        (now & 0x40000u) ? 0x00060000u : 0;
        if (next != color) {
            pio_sm_put_blocking(pio0,0,next);
            color = next;
        }
    }
}
