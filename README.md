# Osobisty trener

Dodatek do Hammerhead Karoo 3. Po każdym znanym zakręcie mówi w słuchawkach i pokazuje kolorem na kafelku, jak poszedł w porównaniu z poprzednim przejazdem. Liczy też mocne minuty i porównuje je z limitem z planu w Intervals.

| Słowo | Kolor | Co znaczy |
|---|---|---|
| idealnie | zielony | lepiej niż poprzednio i najlepiej z ostatnich 10 przejazdów |
| dobrze | zielony | wyraźnie lepiej niż poprzednio |
| bez zmian | szary | bez wyraźnej różnicy |
| słabo | czerwony | wyraźnie gorzej niż poprzednio |
| za ostro | czerwony | wjazd szybszy o co najmniej 3 km/h, ale bez zysku |

**Tryb KOM:** kafelek „Trener: KOM” prowadzi przez segmenty z listy `komy/komy.csv`.

- **5 km przed startem:** dźwięk i zielony. Odpoczywaj. Pod odległością moc i czas rekordu, np. `275 W · 4:38`.
- **100 m przed startem:** dźwięk i czerwony. Rozpędzaj.
- **Na segmencie, po lewej:** `20 m` i zielony: prowadzisz o 20 m. `−20 m` i czerwony: tyle tracisz.
- **Na segmencie, po prawej:** `meta` i szacowane sekundy do końca, liczone z Twojego tempa.
- **Głos na segmencie:** gdy jest dobrze, trener milczy. Odzywa się, gdy jedziesz za słabo mimo zapasu, za mocno, zmienia się prowadzenie albo przewaga topnieje. Prowadzącemu podaje same metry: co 11 s, gdy przewaga jest krucha, co 30 s, gdy bezpieczna.
- **Bez szans:** gdy dajesz maksa, strata rośnie, a na rekord trzeba by mocy, której już nie masz, mówi „Odpuść” i milknie. Ocenia najwcześniej po 45 s i ćwiartce segmentu.
- **Na mecie:** wynik w sekundach. Czas liczy się od najbliższego minięcia startu do najbliższego minięcia mety.
- **Lider jedzie równo**, bo Strava podaje tylko jego czas. Na płaskim to dobre przybliżenie, na pofałdowanym gorsze.
- **Z wczytaną trasą** odległość liczy się po trasie, a kafelek i dźwięki działają w każdym trybie. Bez trasy trzeba wybrać tryb KOM i odległość jest w linii prostej.
- **Od rozpędzania do mety** reszta trenera milczy. W czasie odpoczynku trener mocy popędza tylko na swojej trasie.
- **Nowe segmenty:** droga wyłącznie ze śladu segmentu w Stravie, nie z mapy. dopisz wiersz w `komy/komy.csv` (na końcu waty, można je pominąć) i podnieś w nim numer wersji. Karoo pobierze listę przy starcie, bez nowej wersji dodatku.
- **Wyścig i liczba kółek w próbie:** `app/src/main/assets/wyscig.csv`. Podnieś w nim wersję i dopisz [skip ci] w opisie zmiany, a Karoo też pobierze go samo.

**Trzy tryby i włącznik:** kafelek „Trener: tryb” przełącza zakręty, moc i KOM, a „Trener: włącznik” ucisza wszystko. To samo jest na ekranie dodatku.

**Kafelek w trybie mocy:** lewa połowa to moc docelowa w tym miejscu, prawa to tętno. Szary: za mało, zielony: dobrze, żółty: trochę za dużo, czerwony: dużo za dużo, ciemny: zakręt albo trener czeka. Moc: 88–110% celu zielona, do 120% żółta. Tętno w wyścigu: 166–177 zielone, do 182 żółte.

**Trener mocy:** co sekundę porównuje średnią moc z 3 s z celem dla miejsca, w którym jesteś.

- **Reakcja:** poniżej 70% celu odzywa się po 2 s (przy zerze po 1 s), przy lekkim spadku po 4 s. „Lżej” liczy z 8 s.
- **„Mocniej” tylko z zapasem w tętnie:** w treningu do górnej granicy strefy z planu (ok. 170), w wyścigu do progu. Bez odczytu tętna nie popędza wcale.
- **Sufit tętna:** 6 uderzeń ponad progowe zatrzymuje od razu. W treningu zatrzymuje też minuta na progu, w wyścigu 20 s ponad 180. Po zrywie sufit spada na minutę do 175 (w wyścigu i w próbie wyścigu do 179), a gdy tętno opadnie, trener pozwala wracać.
- **Zrywy:** ponad 342 W na płaskim (399 W na stromym) dłużej niż 5 s to „Nie szarp”. Ich liczbę podaje po kółku.
- **Waty głosem:** przed długą prostą, przed podjazdem i na finiszu, zaokrąglone do 10.
- **Zakręty:** milczy tylko w metrach, w których naprawdę odpuszczasz. Każdy zakręt ma własną strefę, osobno w obu kierunkach (`*_luz.csv`, mediana z mocnych kółek).
- **Nie popędza:** na zjeździe, przy hamowaniu, za szybkim kołem i tuż przed zakrętem.
- **Zmęczenie:** gdy trzy uwagi nic nie dały, a tętno jest wysokie, obniża cel o 2%.
- **Linia kółka:** na Bagateli to linia oficjalnego segmentu Stravy (wiersz `l` w `*_mapa.csv`), 125 m za zakrętem 22. Od niej liczą się czasy, numer kółka i rekord.
- **Duch:** co kilometr mówi, ile zyskujesz do najlepszego kółka w tym kierunku. Nowy rekord zapisuje sam.
- **Cel:** trening uruchomiony na Karoo, potem plan dnia z Intervals (główna część; wyścig 97% progu, czyli ok. 256 W średnio na kółko; mocne kółka od 93% to próba wyścigu z wyścigowymi granicami tętna), a bez planu 100% progu. Procent to wysiłek (NP), więc średnia kółka jest o 8% niższa. Na trasie z profilem (`*_profil.csv`) cel zmienia się z nachyleniem. W spokojny dzień (IF ≤ 0,76) mówi tylko „lżej”.

**Ustawiony wyścig:** plik `app/src/main/assets/wyscig.csv` mówi, na jaki wyścig trener czeka (dzień, trasa, kółka, meta, kółka w próbie). Do tego dnia każda mocna jazda po tej trasie w jej kierunku to próba wyścigu, bez względu na plan dnia i na rozgrzewkę w tym samym zapisie. W dniu wyścigu kółka liczą się od startu zapisu. Po wyścigu wystarczy wpisać następny.

**Wyścig:** gdy w Intervals jest wyścig na dziś, trener liczy kółka od startu jazdy. Liczbę kółek i metę bierze z opisu, np. „4 kółka, meta 600 m za linią”. Trening z dopiskiem „Próba wyścigu: 2 kółka” działa tak samo, więc da się to przećwiczyć. Rozgrzewkę zapisz jako osobną jazdę, bo kółka liczą się od startu zapisu. Bez wpisu zakłada 4 kółka i metę na linii kółka. Na ostatnim kółku:

1. Zapowiada atak na najdłuższej prostej 1,2–3 km przed metą (w styczniu: za zakrętem 11).
2. Liczy z profilu trasy i zapasu mocy, na ile watów starczy do samej kreski. Zwykle ok. 320 W na płaskim i 400 W na podjeździe, z zapasem w tętnie ok. 335 i 430 W.
3. Przed podjazdem i za nim sprawdza tętno. Przy 185 przed podjazdem albo 189 za nim każe trzymać zwykły cel i ruszyć 300 m przed metą.
4. Ostatnie 130 m: wszystko.

Zakręty z tego trybu nie trafiają do historii.

**Bilans zakrętu:** różnica czasu względem poprzedniego przejazdu, liczona od 45 m przed zakrętem do 35 m za nim, tylko w kierunku trasy. Próg oceny to 0,5 s, bo pół sekundy na 20 zakrętach daje 10 s na kółku. Moc nie zmienia oceny: zakręty trenuje się na mocy bliskiej maksymalnej, więc szybciej znaczy lepiej. Moc służy tylko radzie „za dużo siły” przy słabym przejeździe.

**Ekran zakrętu:** na górze minimapa z odcinkiem od poprzedniego do następnego zakrętu. Wybrany zakręt jest większy i w czarnej obwódce, strzałki pokazują kierunek jazdy. Górne przyciski Karoo przewijają zakręty (lewy – poprzedni, prawy – następny), dolny lewy wraca. W trakcie jazdy dotknięcie kafelka oceny otwiera ekran ostatniego zakrętu.

**Mocne minuty:** czas z mocą w strefach Z5–Z7 od początku dnia. Limit pochodzi z linii „BUDŻET: Z5–Z7 ≤ m:ss” w opisie treningu. Klucz do Intervals zostaje tylko w pamięci Karoo.

**Trasy ze Stravy:** przy starcie Karoo i po jeździe dodatek sam naciska „Sync” w dashboardzie Hammerheada i ponawia po błędzie, więc trasy z gwiazdką nie wymagają telefonu. Logowanie przez SRAM jest jednorazowe: telefon skanuje kod QR, a hasło idzie do Karoo zaszyfrowane kluczem z kodu. Dodatek nie zapisuje hasła, a przepustka zostaje tylko w pamięci Karoo. To nieoficjalne wejście i Hammerhead może je zmienić.

**Warunki dnia:** cztery kafelki do profilu jazdy (Sucho, Mokro, Błoto, Lód i śnieg). Dotknięcie ustawia warunki, a ostatnie kółko staje się wzorcem. Każde warunki mają własne normy i rekordy. Drugie dotknięcie w ciągu 10 s cofa wybór. Bez wyboru dzień liczy się jako sucho.

**Trasy** nazywają się od wyścigów, bo w jednym miejscu bywa ich kilka. Lista jest w `app/src/main/assets/trasy.csv`.

**Instalacja:** w Releases przytrzymaj `trener-zakretow.apk`, wybierz Udostępnij i aplikację Hammerhead. Kolejne wersje Karoo pobiera samo.

**Nowa wersja:** podnieś obie liczby w `app/wersja.txt`. Dopisek `-proba` robi wydanie tylko z obrazkami ekranów, którego Karoo nie widzi.

Klucz w `signing/` służy tylko temu, żeby kolejne wersje instalowały się jako aktualizacja.
