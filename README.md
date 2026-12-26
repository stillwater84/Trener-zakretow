# Osobisty trener

Dodatek do Hammerhead Karoo 3. Po każdym znanym zakręcie mówi w słuchawkach i pokazuje kolorem na kafelku, jak poszedł w porównaniu z poprzednim przejazdem. Liczy też mocne minuty i porównuje je z limitem z planu w Intervals.

| Słowo | Kolor | Co znaczy |
|---|---|---|
| idealnie | zielony | lepiej niż poprzednio i najlepiej z ostatnich 10 przejazdów |
| dobrze | zielony | wyraźnie lepiej niż poprzednio |
| bez zmian | szary | bez wyraźnej różnicy |
| słabo | czerwony | wyraźnie gorzej niż poprzednio |
| za ostro | czerwony | wjazd szybszy o co najmniej 3 km/h, ale bez zysku |

**Dwa tryby i włącznik:** kafelek „Trener: tryb” przełącza zakręty i moc, a „Trener: włącznik” ucisza wszystko. To samo jest na ekranie dodatku.

**Trener mocy:** porównuje średnią moc z 6 s z celem i mówi „mocniej”, „lżej” albo „tak trzymaj”. Cel bierze po kolei z: treningu uruchomionego na Karoo, planu dnia z Intervals (główna część treningu; wyścig 97% progu), a bez planu 100% progu. Procent to wysiłek (NP), więc średnia kółka jest o 8% niższa. Na trasie z profilem (`*_profil.csv`) cel zmienia się z nachyleniem tak, żeby całe kółko ze zjazdami i zakrętami dało tę średnią. W spokojny dzień (IF ≤ 0,76) mówi tylko „lżej”. W zakrętach milczy, na zjazdach nie popędza. Hamuje też przy tętnie progowym i gdy kończy się zapas W′. Na znanej trasie po kółku wskazuje prostą z największą rezerwą. Zakręty z tego trybu nie trafiają do historii.

**Bilans zakrętu:** różnica czasu względem poprzedniego przejazdu, liczona od 45 m przed zakrętem do 35 m za nim, tylko w kierunku trasy. Próg oceny to 0,5 s, bo pół sekundy na 20 zakrętach daje 10 s na kółku. Moc nie zmienia oceny: zakręty trenuje się na mocy bliskiej maksymalnej, więc szybciej znaczy lepiej. Moc służy tylko radzie „za dużo siły” przy słabym przejeździe.

**Ekran zakrętu:** na górze minimapa z odcinkiem od poprzedniego do następnego zakrętu. Wybrany zakręt jest większy i w czarnej obwódce, strzałki pokazują kierunek jazdy. Górne przyciski Karoo przewijają zakręty (lewy – poprzedni, prawy – następny), dolny lewy wraca. W trakcie jazdy dotknięcie kafelka oceny otwiera ekran ostatniego zakrętu.

**Mocne minuty:** czas z mocą w strefach Z5–Z7 od początku dnia. Limit pochodzi z linii „BUDŻET: Z5–Z7 ≤ m:ss” w opisie treningu. Klucz do Intervals zostaje tylko w pamięci Karoo.

**Trasy ze Stravy:** przy starcie Karoo i po jeździe dodatek sam naciska „Sync” w dashboardzie Hammerheada i ponawia po błędzie, więc trasy z gwiazdką nie wymagają telefonu. Logowanie przez SRAM jest jednorazowe: telefon skanuje kod QR, a hasło idzie do Karoo zaszyfrowane kluczem z kodu. Dodatek nie zapisuje hasła, a przepustka zostaje tylko w pamięci Karoo. To nieoficjalne wejście i Hammerhead może je zmienić.

**Warunki dnia:** cztery kafelki do profilu jazdy (Sucho, Mokro, Błoto, Lód i śnieg). Dotknięcie ustawia warunki, a ostatnie kółko staje się wzorcem. Każde warunki mają własne normy i rekordy. Drugie dotknięcie w ciągu 10 s cofa wybór. Bez wyboru dzień liczy się jako sucho.

**Trasy** nazywają się od wyścigów, bo w jednym miejscu bywa ich kilka. Lista jest w `app/src/main/assets/trasy.csv`.

**Instalacja:** w Releases przytrzymaj `trener-zakretow.apk`, wybierz Udostępnij i aplikację Hammerhead. Kolejne wersje Karoo pobiera samo.

**Nowa wersja:** podnieś obie liczby w `app/wersja.txt`. Dopisek `-proba` robi wydanie tylko z obrazkami ekranów, którego Karoo nie widzi.

Klucz w `signing/` służy tylko temu, żeby kolejne wersje instalowały się jako aktualizacja.
