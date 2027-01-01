"""Nagrywa komunikaty do app/src/main/res/raw.

python tools/nagrania.py espeak         prosty głos zapasowy
python tools/nagrania.py MODEL.onnx     naturalny głos Piper, używany przy budowaniu
"""
import subprocess
import sys
import tempfile
import wave
from pathlib import Path

OUT = Path(__file__).parent.parent / "app/src/main/res/raw"
NUMBERS = ("zero jeden dwa trzy cztery pięć sześć siedem osiem dziewięć dziesięć jedenaście dwanaście trzynaście "
           "czternaście piętnaście szesnaście siedemnaście osiemnaście dziewiętnaście dwadzieścia").split()
NUMBERS += ["dwadzieścia jeden", "dwadzieścia dwa", "dwadzieścia trzy"]
CLIPS = {"idealnie": "Idealnie!", "dobrze": "Dobrze.", "rowno": "Bez zmian.", "slabo": "Słabo.", "za_ostro": "Za szybki wjazd.",
         "zapisany": "Zapisany.", "kolko": "Koniec kółka.", "polowa": "Połowa budżetu.", "limit": "Budżet wykorzystany.",
         "sucho": "Sucho.", "mokro": "Mokro.", "bloto": "Błoto.", "lod": "Lód.", "cofnieto": "Cofnięto.",
         "wzorzec": "Wzorzec: ostatnie kółko.", "smielej_wjedz": "Śmielej wjedź.", "mniej_hamuj": "Mniej hamuj.",
         "szybciej_wyjedz": "Szybciej wyjedź.", "za_duzo_sily": "Za dużo siły.", "do_poprawy": "Do poprawy:",
         "gotowy": "Trener gotowy.", "nie_wybrano": "Nie wybrano.",
         "mocniej": "Mocniej!", "docisnij": "Dawaj, dociśnij!", "jeszcze_troche": "Jeszcze trochę!",
         "halo": "Halo, pedałujemy!", "nie_spij": "Nie śpij!", "cisnij": "Ciśnij, ciśnij!", "noga_na_pedal": "Noga na pedał!",
         "lzej": "Lżej.", "spokojnie": "Spokojniej.", "o_to_chodzi": "O to chodzi!", "dobrze_tak": "Dobrze, tak!",
         "trzymaj": "Tak trzymaj.", "noga_podaje": "Noga podaje!", "rywal": "Rywal cię goni!",
         "nie_odpuszczaj": "Nie odpuszczaj!", "pieknie": "Pięknie jedziesz!", "walcz": "Walcz, walcz!",
         "mocny": "Jesteś mocny!", "dluga_prosta": "Długa prosta, ciśnij!", "ogien": "Teraz ognia!",
         "przystopuj": "Przystopuj!", "granica": "Tętno na granicy, odpuść.", "zlap_oddech": "Złap oddech.",
         "zapas_cisnij": "Tętno ma zapas, ciśnij!", "podnosimy": "Tętno ma zapas. Dokładamy.",
         "obnizamy": "Tętno wysoko. Trochę ujmujemy.", "zapas_tetna": "Jest zapas.", "tetno_ok": "W sam raz.",
         "tetno_gora": "Na granicy.", "podjazd": "Podjazd, tu zyskujesz!", "ostatni_km": "Ostatni kilometr!",
         "start_za_nami": "Start za nami, teraz równo.", "rekord": "Rekord kółka!", "szybciej_o": "Szybciej o",
         "wolniej_o": "Wolniej o", "rowno_z_rekordem": "Równo z rekordem.",
         "zaczynamy": "Zaczynamy!", "tryb_zakrety": "Trener zakrętów.", "tryb_moc": "Trener mocy.", "tryb_kom": "Tryb kom.",
         "kom_odpoczywaj": "Zbliża się kom. Odpoczywaj.", "kom_rozpedzaj": "Sto metrów. Rozpędzaj!",
         "kom_start": "Start segmentu, jedź!", "kom_zdobyty": "Kom jest twój! Brawo!", "kom_zabraklo": "Koniec. Do koma zabrakło:",
         "kom_rowno": "Łeb w łeb z liderem.", "kp_daleko": "Masz ponad dwieście metrów przewagi.", "ks_daleko": "Strata ponad dwieście metrów.",
         "kom_wychodzisz": "Wychodzisz na prowadzenie!", "kom_wyprzedza": "Lider cię wyprzedza.",
         "kom_zapas": "Masz zapas mocy, dołóż.", "kom_zapas_spokoj": "Masz zapas. Jedź równo.",
         "kom_przystopuj": "Delikatnie przystopuj, nie spal się.", "kom_nie_spal": "Jedziesz ponad stan. Trochę lżej.",
         "kom_zapas_gon": "Masz zapas mocy, goń!", "kom_do_odrobienia": "Do odrobienia. Trzymaj moc.",
         "kom_rowno_odrobisz": "Trochę równiej, odrobisz to.", "kom_gon": "Goń go!", "kom_oddychaj": "Oddychaj, kręć równo.",
         "kom_dowiez": "Dowieź to, kom jest blisko!", "kom_odpusc": "Tym razem bez szans. Odpuść, oszczędzaj nogi.",
         "kom_topnieje": "Przewaga topnieje, trzymaj!", "kom_topnieje_dodaj": "Przewaga topnieje, dołóż!",
         "kom_wracasz": "Wracasz do gry! Prowadzisz!",
         "trener_wlaczony": "Trener włączony.", "trener_wylaczony": "Trener wyłączony.",
         "mocny_poczatek": "Za mocny początek.", "rezerwa": "Rezerwa na prostej za zakrętem:",
         "rowne_proste": "Równo na prostych.",
         "mozesz_mocniej": "Możesz mocniej.", "nie_szarp": "Nie szarp, jedź równo.", "rowniej": "Równiej, bez zrywów.",
         "po_zrywie": "To po zrywie. Odpuść chwilę.", "wracaj": "Tętno spadło, możesz wracać.",
         "brak_tetna": "Nie widzę tętna, więc nie popędzam.", "prosta_rowno": "Długa prosta, równo.",
         "podjazd_rowno": "Podjazd, równo.", "linia": "Linia! Start kółka.", "szarpniecia": "Szarpnięcia:",
         "rowna_jazda": "Równa jazda, brawo!", "ostatnie_kolko": "Ostatnie kółko!", "atak_za": "Atak za zakrętem:",
         "zaraz_atak": "Za chwilę atak!", "atak": "Atak!", "jeszcze_nie": "Jeszcze nie. Trzymaj.",
         "utrzymaj": "Tylko utrzymaj, nie dokładaj.", "wszystko": "Teraz wszystko, do kreski!", "dawaj": "Dawaj, dawaj, dawaj!",
         "meta": "Meta! Brawo, to był mocny wyścig."}
CLIPS |= {f"n{i}": f"{word.capitalize()}." for i, word in enumerate(NUMBERS)}
TENS = {2: "dwadzieścia", 3: "trzydzieści", 4: "czterdzieści", 5: "pięćdziesiąt", 6: "sześćdziesiąt", 7: "siedemdziesiąt",
        8: "osiemdziesiąt", 9: "dziewięćdziesiąt"}


def number(n):
    return NUMBERS[n] if n <= 20 else (TENS[n // 10] + (" " + NUMBERS[n % 10] if n % 10 else ""))


def seconds(n):
    if n == 1:
        return "jedną sekundę."
    few = n % 10 in (2, 3, 4) and n not in (12, 13, 14)
    word = number(n)[:-3] + "dwie" if few and n % 10 == 2 else number(n)
    return word + (" sekundy." if few else " sekund.")


HUNDREDS = {1: "sto", 2: "dwieście", 3: "trzysta", 4: "czterysta"}
ORDINALS = "pierwsze drugie trzecie czwarte piąte szóste siódme ósme dziewiąte dziesiąte jedenaste dwunaste".split()
OF = {2: "dwóch", 3: "trzech", 4: "czterech", 5: "pięciu", 6: "sześciu", 7: "siedmiu", 8: "ośmiu"}


def watts(n):
    return (HUNDREDS[n // 100] + (" " + number(n % 100) if n % 100 else "")).capitalize() + "."


# Tętno, waty, kółka i różnica do najlepszego kółka. Zakresy muszą zgadzać się z Voice w TrenerMocy.kt.
CLIPS |= {f"t{n}": f"Tętno sto {number(n - 100)}." for n in range(120, 196)}
CLIPS |= {f"w{n}": watts(n) for n in range(150, 451, 10)}
CLIPS |= {f"k{n}": f"Kółko {ORDINALS[n - 1]}." for n in range(1, 13)}
CLIPS |= {f"k{n}z{m}": f"Kółko {ORDINALS[n - 1]} z {OF[m]}." for m in OF for n in range(1, m)}
CLIPS |= {f"s{n}": seconds(n) for n in range(1, 41)}


def meters(n):
    """Tylko wielokrotności piątki, więc zawsze „metrów”."""
    return (number(n) if n < 100 else HUNDREDS[n // 100] + (" " + number(n % 100) if n % 100 else "")) + " metrów"


# Przewaga i strata na KOM-ie. Zakres musi zgadzać się z KomDoping.distance.
CLIPS |= {f"kp{n}": f"Masz {meters(n)} przewagi." for n in [*range(5, 101, 5), *range(110, 201, 10)]}
CLIPS |= {f"ks{n}": f"Strata {meters(n)}." for n in [*range(5, 101, 5), *range(110, 201, 10)]}


def espeak():
    import ctypes
    import espeakng_loader
    lib = ctypes.CDLL(espeakng_loader.get_library_path())
    rate = lib.espeak_Initialize(2, 0, espeakng_loader.get_data_path().encode(), 0)
    lib.espeak_SetVoiceByName(b"pl")
    lib.espeak_SetParameter(1, 150, 0)
    sound = bytearray()
    callback = ctypes.CFUNCTYPE(ctypes.c_int, ctypes.POINTER(ctypes.c_short), ctypes.c_int, ctypes.c_void_p)(
        lambda data, n, _: sound.extend(ctypes.string_at(data, n * 2)) and 0 or 0 if data else 0)
    lib.espeak_SetSynthCallback(callback)

    def say(text, wav):
        sound.clear()
        raw = text.encode()
        lib.espeak_Synth(raw, len(raw) + 1, 0, 0, 0, 1, None, None)
        lib.espeak_Synchronize()
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(rate)
        wav.writeframes(bytes(sound))
    say.keep = callback
    return say


def piper(model):
    from piper_tts import PiperVoice
    voice = PiperVoice.load(model)
    return lambda text, wav: voice.synthesize_wav(text, wav)


say = espeak() if sys.argv[1] == "espeak" else piper(sys.argv[1])
OUT.mkdir(parents=True, exist_ok=True)
with tempfile.TemporaryDirectory() as tmp:
    made = {}
    for name, text in CLIPS.items():
        path = Path(tmp) / f"{name}.wav"
        with wave.open(str(path), "wb") as wav:
            say(text, wav)
        with wave.open(str(path)) as wav:
            length = wav.getnframes() / wav.getframerate()
        if not 0.2 < length < 4:
            sys.exit(f"Złe nagranie {name}: {length:.2f} s")
        made[name] = path
    for name, path in made.items():
        # Przycięcie ciszy, wyrównana głośność i krótki początek, żeby Bluetooth nie zjadł pierwszej głoski.
        filters = ("silenceremove=1:0:-45dB,areverse,silenceremove=1:0:-45dB,areverse,"
                   "loudnorm=I=-14:TP=-1.5,aresample=44100,adelay=180,apad=pad_dur=0.1")
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", path, "-af", filters, "-ac", "1", "-c:a", "libvorbis",
                        "-q:a", "4", OUT / f"{name}.ogg"], check=True)
print(f"Nagrania: {len(made)}")
