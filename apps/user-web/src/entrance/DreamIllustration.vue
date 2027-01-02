<!-- Fixed 1600 × 960 drawing coordinates are shared with the interactive star field. -->
<template>
  <svg id="mm-universe" viewBox="0 0 1600 960" preserveAspectRatio="none" xmlns="http://www.w3.org/2000/svg">
    <defs>
      <g id="mm-spark">
        <path d="M0 -12Q.95 -.8 9 0Q1 .75 0 12Q-1 1 -9 0Q-1 -1 0 -12Z"/>
      </g>
      <path id="mm-arr" d="M0 0H19M12 -7L19 0L12 7" fill="none" stroke="currentColor" stroke-width="1.65" stroke-linecap="round" stroke-linejoin="round"/>
      <radialGradient id="mm-night" cx="71%" cy="46%" r="72%">
        <stop stop-color="#8070b8"/>
        <stop offset=".26" stop-color="#4b4080"/>
        <stop offset=".48" stop-color="#29244f"/>
        <stop offset=".74" stop-color="#17132e"/>
        <stop offset="1" stop-color="#0e0c1e"/>
      </radialGradient>
      <radialGradient id="mm-dawn" cx="68%" cy="44%" r="65%">
        <stop stop-color="#bbc3e8"/>
        <stop offset=".43" stop-color="#e4dfed"/>
        <stop offset=".86" stop-color="#faf6ec"/>
        <stop offset="1" stop-color="#f6f2e7"/>
      </radialGradient>
      <radialGradient id="mm-sun" cx=".25" cy=".33" r=".85">
        <stop stop-color="var(--sun1)"/>
        <stop offset=".4" stop-color="#f5d5b8"/>
        <stop offset=".67" stop-color="var(--sun2)"/>
        <stop offset="1" stop-color="var(--sun3)"/>
      </radialGradient>
      <linearGradient id="mm-ore" x1="0%" y1="0%" x2="85%" y2="75%">
        <stop stop-color="#eeb979"/>
        <stop offset=".32" stop-color="#fff0be"/>
        <stop offset=".62" stop-color="#f3ce93"/>
        <stop offset="1" stop-color="#bf823f"/>
      </linearGradient>
      <linearGradient id="mm-cta" y1="0" x2="1" y2=".3">
        <stop stop-color="#ffedc4"/>
        <stop offset="1" stop-color="#edc383"/>
      </linearGradient>
      <linearGradient id="mm-jade" x1="0" y1="0" x2=".6" y2="1">
        <stop stop-color="#c4faff"/>
        <stop offset=".5" stop-color="#9fa7ea"/>
        <stop offset="1" stop-color="#544289"/>
      </linearGradient>
      <radialGradient id="mm-light">
        <stop stop-color="#fff5c7"/>
        <stop offset=".2" stop-color="#ffdc88" stop-opacity=".67"/>
        <stop offset=".62" stop-color="#ffd695" stop-opacity=".15"/>
        <stop offset="1" stop-color="#ffcfa0" stop-opacity="0"/>
      </radialGradient>
      <radialGradient id="mm-blush">
        <stop stop-color="#fcacb9" stop-opacity=".62"/>
        <stop offset="1" stop-color="#bf6dbd" stop-opacity="0"/>
      </radialGradient>
      <radialGradient id="mm-blueGlow">
        <stop stop-color="#9feaff" stop-opacity=".68"/>
        <stop offset="1" stop-color="#638bf9" stop-opacity="0"/>
      </radialGradient>
      <g id="mm-stardust" fill="currentColor">
        <circle r="1.8" cx="32" cy="45"/>
        <circle r=".9" cx="75" cy="115"/>
        <circle r="1" cx="241" cy="124"/>
        <circle r="2" cx="256" cy="155"/>
        <circle r="1.5" cx="224" cy="74"/>
        <circle r="1" cx="225" cy="65"/>
        <circle r="1.3" cx="126" cy="140"/>
        <circle r=".9" cx="121" cy="20"/>
        <path d="M62 77h71m12 0h31m83 12h21M9 156h87m88 32h123M1 25h81M210 46h65M78 165h60M176 113h43M95 100h23M240 179h75" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-dasharray=".2 25 .3 8 .1 13 .2 26" opacity=".72"/>
        <use href="#mm-spark" transform="translate(170 55) scale(.46)"/>
      </g>
      <g id="mm-plume" stroke="currentColor" stroke-width=".85" fill="none">
        <path id="mm-pl1" d="M0 0C85 -54 192 -46 284 -21S489 53 607 -72S829 -217 1039 -170"/>
        <use href="#mm-pl1" transform="translate(0 4) scale(1 .963)"/>
        <use href="#mm-pl1" transform="translate(0 8) scale(1 .926)"/>
        <use href="#mm-pl1" transform="translate(0 12) scale(1 .889)"/>
        <use href="#mm-pl1" transform="translate(0 16) scale(1 .852)"/>
        <use href="#mm-pl1" transform="translate(0 20) scale(1 .815)"/>
        <use href="#mm-pl1" transform="translate(0 24) scale(1 .778)"/>
        <use href="#mm-pl1" transform="translate(0 28) scale(1 .741)"/>
      </g>
      <g id="mm-stars" color="var(--star)">
        <use href="#mm-stardust" x="460" y="40" opacity=".52"/>
        <use href="#mm-stardust" transform="translate(725 302) rotate(152)" opacity=".69"/>
        <use href="#mm-stardust" x="669" y="292"/>
        <use href="#mm-stardust" transform="translate(955 250) rotate(189)" opacity=".76"/>
        <use href="#mm-stardust" x="1276" y="87" opacity=".88"/>
        <use href="#mm-stardust" x="1356" y="292" opacity=".92"/>
        <use href="#mm-stardust" x="511" y="590" opacity=".81"/>
        <use href="#mm-stardust" x="1020" y="40" opacity=".8"/>
        <use href="#mm-stardust" x="111" y="114" opacity=".28"/>
        <use href="#mm-spark" transform="translate(733 249) scale(.9)" fill="#ffdfac"/>
        <use href="#mm-spark" transform="translate(633 487) scale(.61)" fill="#c7c9fc"/>
        <use href="#mm-spark" transform="translate(1480 159) scale(.62)" fill="#e8ccf9"/>
      </g>
      <g id="mm-disk">
        <circle cx="1116" cy="471" r="486" fill="url(#mm-light)" opacity=".36"/>
        <circle cx="1116" cy="471" r="295" fill="url(#mm-sun)" stroke="#ffe2bb" stroke-width="1.4"/>
        <g fill="none" stroke="#fff7d6" opacity=".61">
          <circle cx="1116" cy="471" r="286" stroke-dasharray="1 6" stroke-width="3"/>
          <circle cx="1116" cy="471" r="274" stroke-width=".8"/>
          <path d="M885 297H1119M897 305H1047M961 251H1326M925 263H1022M879 345H1010M1124 279H1323M841 421H895" stroke-width="1"/>
        </g>
        <circle cx="1116" cy="471" r="262" fill="none" stroke="#f7eee1" stroke-dasharray="20 19 7 33 50 108 33 65" opacity=".58"/>
        <circle cx="849" cy="204" r="33" fill="url(#mm-light)"/>
        <circle cx="849" cy="204" r="3.7" fill="#fff4cf"/>
        <circle cx="1364" cy="235" r="40" fill="url(#mm-light)"/>
        <use href="#mm-spark" x="1364" y="235" fill="#fff3da"/>
        <path d="M700 198L765 229L818 148L895 181L960 113M1392 310L1467 258L1526 335L1609 284" stroke="currentColor" opacity=".46" stroke-width=".8" fill="none"/>
        <g fill="currentColor">
          <circle cx="700" cy="198" r="2"/>
          <circle cx="765" cy="229" r="2.8"/>
          <circle cx="818" cy="148" r="3"/>
          <circle cx="895" cy="181" r="1.6"/>
          <circle cx="960" cy="113" r="2.5"/>
          <circle cx="1467" cy="258" r="3.4"/>
          <circle cx="1526" cy="335" r="2"/>
        </g>
      </g>
      <linearGradient id="mm-fur" x1="0" y1=".12" x2=".84" y2=".8">
        <stop stop-color="#536496"/>
        <stop offset=".22" stop-color="#282750"/>
        <stop offset=".6" stop-color="#151331"/>
        <stop offset=".92" stop-color="#343161"/>
        <stop offset="1" stop-color="#555087"/>
      </linearGradient>
      <linearGradient id="mm-flame" x1="0" y1="1" x2=".64" y2="0">
        <stop stop-color="#222346"/>
        <stop offset=".52" stop-color="#4e548c"/>
        <stop offset=".79" stop-color="#969cd8"/>
        <stop offset="1" stop-color="#ebdcfd"/>
      </linearGradient>
      <linearGradient id="mm-deep" x1=".2" y1="1" x2=".92" y2=".05">
        <stop stop-color="#12132f"/>
        <stop offset=".42" stop-color="#292850"/>
        <stop offset=".85" stop-color="#696cb3"/>
        <stop offset="1" stop-color="#a79ee3"/>
      </linearGradient>
      <linearGradient id="mm-whisker" x1=".02" y1=".46" x2=".96" y2=".59">
        <stop stop-color="#e8c79b"/>
        <stop offset=".25" stop-color="#ffefc8"/>
        <stop offset=".8" stop-color="#bbade7"/>
        <stop offset="1" stop-color="#cbdcff"/>
      </linearGradient>
      <radialGradient id="mm-glass" cx=".38" cy=".36" r=".67">
        <stop stop-color="#c6dcfe"/>
        <stop offset=".34" stop-color="#9f94d7"/>
        <stop offset=".62" stop-color="#584f9c"/>
        <stop offset=".85" stop-color="#30265e"/>
        <stop offset=".98" stop-color="#f5ccad"/>
        <stop offset="1" stop-color="#ffe4ae"/>
      </radialGradient>
      <linearGradient id="mm-breach" x1=".13" y1=".18" x2=".49" y2="1">
        <stop stop-color="#fff5ce"/>
        <stop offset=".32" stop-color="#a8e2f6"/>
        <stop offset=".7" stop-color="#879fdf"/>
        <stop offset=".88" stop-color="#fff0c6"/>
        <stop offset="1" stop-color="#e2d2ff"/>
      </linearGradient>
      <g id="mm-whale" stroke-linejoin="round" stroke-linecap="round">
        <path d="M-51 -11Q-25 -31 -5 -23Q14 -18 24 -3Q31 5 42 1Q44 -11 56 -13Q54 -8 55 -3Q53 2 46 3Q53 6 54 12Q46 10 42 4Q29 10 14 5Q-4 1 -18 4Q-49 5 -51 -11Z" fill="url(#mm-breach)" stroke="#fff1cd" stroke-width=".88"/>
        <path d="M-49 -8Q-19 -10 -4 -18Q-19 -9 -48 -6M-47 -4Q-28 -3 -14 -10Q-27 -1 -47 -4Z" fill="#4f5193"/>
        <path d="M-22 -5Q-18 10 0 16L-6 6Q-12 1 -14 -6" fill="url(#mm-breach)" stroke="#fff5db" stroke-width=".7"/>
        <path d="M13 -10L17 -15L18 -8Z" fill="#94bde7"/>
        <circle cx="-31" cy="-12" r="1.4" fill="#403b71"/>
      </g>
      <g id="mm-rising" fill="none" stroke="var(--rising)" stroke-linecap="round">
        <path d="M685 585C628 480 736 532 740 481S796 448 809 463" stroke-width="1.8"/>
        <path d="M697 597C590 485 756 559 731 466S778 405 810 467" stroke-width=".83"/>
        <path d="M698 585C706 529 658 517 709 493S730 410 807 458" stroke-width="2.3" stroke-dasharray=".4 6 1 9 .1 15"/>
        <path d="M715 593C591 507 735 535 753 480S805 448 814 465" stroke-width="3" stroke-dasharray=".1 15 .1 9 .1 7"/>
      </g>
      <linearGradient id="mm-pool" x1="0" x2="0" y1="0" y2="1">
        <stop stop-color="#171636" stop-opacity="0"/>
        <stop offset=".7" stop-color="#100f26"/>
        <stop offset="1" stop-color="#0d0b1e"/>
      </linearGradient>
      <linearGradient id="mm-pale" x1="0" x2="0" y1="0" y2="1">
        <stop stop-color="#fbf5ec" stop-opacity="0"/>
        <stop offset=".86" stop-color="#faf6ed"/>
      </linearGradient>
      <linearGradient id="mm-mountain" x1="0" x2=".28" y1=".1" y2=".94">
        <stop stop-color="var(--peak1)"/>
        <stop offset=".62" stop-color="var(--peak2)"/>
        <stop offset="1" stop-color="var(--peak3)"/>
      </linearGradient>
      <g id="mm-ridgeline">
        <path d="M-50 780L30 753L80 775L116 770L186 789L242 777L320 787L371 776L413 778L462 748L495 743L534 719L564 739L599 727L638 750L732 768L820 750L854 738L921 685L945 697L985 647L1005 648L1031 611L1060 633L1074 624L1097 652L1163 721L1226 732L1284 685L1308 688L1377 631L1404 640L1439 617L1467 627L1496 595L1528 604L1644 522V883H-50Z" fill="url(#mm-mountain)" stroke="url(#mm-whisker)" stroke-width="1.3"/>
        <path d="M831 750L925 690L901 736L986 650L963 706L1029 616L1003 675L1060 636L990 743L917 763ZM1293 704L1376 636L1358 682L1439 623L1410 674L1496 602L1484 641L1577 575L1540 644L1419 702Z" fill="url(#mm-jade)" opacity=".43"/>
      </g>
      <g id="mm-ripples" fill="none" stroke="currentColor">
        <ellipse rx="45" ry="4"/>
        <ellipse rx="75" ry="7" stroke-dasharray="189 24 78 46"/>
        <ellipse rx="116" ry="12" stroke-dasharray="43 27 218 120 340" opacity=".8"/>
        <ellipse rx="168" ry="17" stroke-dasharray="57 32 82 36 152 92 283 62" opacity=".7"/>
        <ellipse rx="237" ry="26" opacity=".41" stroke-dasharray="82 126 312 110"/>
        <ellipse rx="322" ry="36" stroke-dasharray="395 120 172" opacity=".25"/>
      </g>
      <linearGradient id="mm-back" x1=".29" y1="0" x2=".45" y2="1">
        <stop stop-color="#e6fbff"/>
        <stop offset=".11" stop-color="#8bcbe4"/>
        <stop offset=".32" stop-color="#5d87cb"/>
        <stop offset=".64" stop-color="#3f458a"/>
        <stop offset="1" stop-color="#1c1d49"/>
      </linearGradient>
      <linearGradient id="mm-fin" x1=".32" y1=".03" x2=".73" y2=".91">
        <stop stop-color="#36376f"/>
        <stop offset=".32" stop-color="#5869a9"/>
        <stop offset=".72" stop-color="#8fbfd3"/>
        <stop offset="1" stop-color="#f9e6bf"/>
      </linearGradient>
      <linearGradient id="mm-belly" x1=".2" y1=".9" x2=".44" y2=".2">
        <stop stop-color="#f9e5ba"/>
        <stop offset=".49" stop-color="#9caedc"/>
        <stop offset="1" stop-color="#605e9f"/>
      </linearGradient>
      <linearGradient id="mm-foam" x1=".2" y1="0" x2=".35" y2="1">
        <stop stop-color="#fff7dc"/>
        <stop offset=".27" stop-color="#b5c2f3"/>
        <stop offset=".79" stop-color="#666fc1" stop-opacity=".5"/>
        <stop offset="1" stop-color="#6e78bb" stop-opacity="0"/>
      </linearGradient>
      <radialGradient id="mm-vortex">
        <stop stop-color="#fffaca"/>
        <stop offset=".18" stop-color="#ffdfa3" stop-opacity=".82"/>
        <stop offset=".6" stop-color="#eb9ae0" stop-opacity=".35"/>
        <stop offset="1" stop-color="#8c7afb" stop-opacity="0"/>
      </radialGradient>
      <path id="mm-stream" d="M0 0C56 -76 130 20 261 -26C340 -54 361 -149 489 -136C584 -126 595 -69 742 -191" stroke-linecap="round" fill="none"/>
      <g id="mm-cloudSpray" stroke-linecap="round">
        <path d="M0 0Q81 21 157 -47C229 -120 264 -35 321 -89C306 -52 259 -58 229 -45Q259 -46 296 -38Q207 -45 184 22Q140 58 100 98Z" fill="url(#mm-foam)" opacity=".35"/>
        <path d="M0 0Q81 21 157 -47C229 -120 264 -35 321 -89M26 9C134 17 152 -62 220 -65M51 21C135 7 199 -54 283 -46" stroke="url(#mm-whisker)" stroke-width="1.6" fill="none"/>
        <path d="M42 -7Q97 -9 165 -68T327 -110" fill="none" stroke="#fff2bd" stroke-width="3" stroke-dasharray=".1 10 .2 15 .1 5"/>
      </g>
    </defs>
    <g id="mm-atmos">
      <rect width="1600" height="960" fill="url(#mm-night)"/>
      <rect id="mm-morning" width="1600" height="960" fill="url(#mm-dawn)"/>
      <ellipse id="mm-bloom" cx="1023" cy="744" rx="658" ry="232" fill="url(#mm-blush)" opacity=".48"/>
      <g id="mm-starLayer">
        <use href="#mm-stars"/>
      </g>
      <g id="mm-solar">
        <use href="#mm-disk"/>
        <g transform="translate(1116 471)">
          <g id="mm-align">
            <g id="mm-orbit" fill="none" stroke="currentColor">
              <g id="mm-ticks">
                <circle r="342" opacity=".56" stroke-width=".9"/>
                <circle r="351" opacity=".81" stroke-dasharray="1 7.41" stroke-width="4"/>
                <circle r="362" opacity=".83" stroke-dasharray="1 93.77" stroke-width="15"/>
                <circle r="378" opacity=".28" stroke-width=".8"/>
                <circle r="318" opacity=".68" stroke-dasharray="385 19 32 31 580 30" stroke-width="1.6"/>
              </g>
              <path d="M-347 0H397 M0 -389V379 M-268 -268L268 268M-268 268L268 -268" opacity=".37" stroke-width=".7"/>
              <path d="M-345 -49A351 351 0 0 1 -192 -294M64 -345A351 351 0 0 1 224 -271" stroke-width="3"/>
              <path d="M0 -395L6 -375L0 -368L-6 -375Z M392 0L376 -6L368 0L376 6Z" fill="currentColor"/>
              <circle cx="-267" cy="-267" r="7"/>
              <circle cx="-267" cy="-267" r="3" fill="currentColor"/>
              <g id="mm-tilt">
                <ellipse rx="539" ry="148" transform="rotate(-28)" stroke-width=".95" opacity=".7"/>
                <ellipse rx="547" ry="157" transform="rotate(-28)" stroke-width=".8" stroke-dasharray="3 6" opacity=".41"/>
                <ellipse rx="532" ry="193" transform="rotate(-39)" opacity=".33"/>
              </g>
            </g>
          </g>
        </g>
      </g>
    </g>
    <g id="mm-being">
      <g id="mm-bow">
        <g id="mm-breath">
          <g id="mm-mane" stroke-linejoin="round">
            <path fill="url(#mm-deep)" d="M1034 341Q1024 288 1133 266C1221 253 1252 213 1245 165Q1296 203 1259 269C1305 221 1421 255 1445 183Q1460 256 1365 301C1469 257 1585 376 1646 257L1660 824L1053 774L1088 558Z"/>
            <path fill="url(#mm-flame)" stroke="url(#mm-whisker)" stroke-width="1.5" d="M1080 362C1107 232 1284 309 1248 171C1302 254 1212 302 1177 331C1307 194 1375 320 1446 178Q1466 273 1319 321C1462 274 1538 414 1641 270C1576 410 1457 338 1408 359C1481 363 1496 419 1603 381C1456 466 1348 326 1242 474L1135 478Z"/>
            <path fill="url(#mm-deep)" d="M1164 404C1226 264 1428 297 1442 201C1437 306 1308 299 1265 366Q1326 320 1415 332C1320 337 1291 408 1211 511Q1244 446 1164 404Z"/>
            <path fill="url(#mm-flame)" stroke="url(#mm-whisker)" stroke-width="1.2" d="M1145 402C1302 443 1304 303 1431 346C1485 364 1505 405 1557 403Q1517 419 1467 404C1550 449 1606 421 1634 384Q1600 511 1468 464C1346 428 1299 585 1163 540Z"/>
            <path fill="url(#mm-deep)" d="M1156 457Q1250 447 1314 397C1458 294 1503 521 1620 426Q1575 502 1456 466C1350 447 1333 583 1189 564Z"/>
            <path fill="url(#mm-flame)" stroke="url(#mm-whisker)" stroke-width="1.2" d="M1126 516C1297 591 1297 423 1419 445C1546 470 1494 608 1654 512C1551 640 1491 535 1414 554C1461 570 1440 647 1600 589C1499 715 1405 561 1298 659L1082 620Z"/>
            <path fill="url(#mm-deep)" d="M1087 570C1258 595 1337 410 1446 491Q1409 479 1369 536C1440 504 1483 565 1527 558C1413 566 1400 519 1320 629Q1487 582 1623 706L1640 796L1079 762Z"/>
            <path fill="url(#mm-fur)" d="M1088 553C1159 694 1350 501 1428 552C1377 551 1356 614 1339 646C1430 598 1545 666 1634 642L1623 787L995 779Z"/>
            <path d="M1216 336Q1268 302 1358 288T1446 181M1254 361C1387 258 1489 366 1585 323M1208 443C1318 437 1354 333 1435 362S1512 462 1629 413M1155 528C1273 553 1312 455 1389 456S1506 590 1607 540M1140 555C1300 590 1324 415 1464 504M1222 402C1350 372 1332 323 1440 340" fill="none" stroke="url(#mm-whisker)" stroke-width="1.7" opacity=".84"/>
            <path d="M1178 360C1350 230 1362 318 1434 202M1190 421C1305 401 1359 281 1464 363S1598 384 1619 379M1144 537C1299 588 1326 361 1481 482S1666 366 1688 477" fill="none" stroke="#fff2cc" stroke-linecap="round" stroke-width="2.1" stroke-dasharray=".1 6 .1 7 .1 4 .1 11" opacity=".95"/>
          </g>
          <g id="mm-face" stroke-linecap="round" stroke-linejoin="round">
            <path fill="url(#mm-fur)" stroke="url(#mm-ore)" stroke-width="2.5" d="M1220 339C1180 290 1132 271 1063 283C965 299 933 352 920 405C906 459 888 497 854 506C828 513 807 492 821 464C780 464 760 510 784 550C807 588 868 593 916 561Q947 536 972 506C991 530 1028 530 1056 511Q1096 560 1065 611Q1087 605 1114 580Q1112 620 1084 641C1197 635 1198 530 1259 516C1235 518 1212 513 1190 507C1257 478 1250 404 1307 384Q1264 385 1246 390Z"/>
            <path fill="url(#mm-deep)" d="M794 558Q760 497 817 466C793 495 827 549 871 533C965 500 914 328 1097 296Q1031 333 1016 366L1075 338Q1013 393 985 442C975 490 872 636 794 558Z"/>
            <path fill="url(#mm-flame)" d="M821 464Q783 479 799 510C839 573 926 480 930 403Q917 509 863 531Q776 565 785 492Q791 472 821 464Z"/>
            <path fill="url(#mm-ore)" d="M777 511Q777 476 823 462Q812 467 811 479Q792 479 777 511ZM787 550Q845 615 949 521Q851 632 787 550Z"/>
            <path fill="#101129" d="M966 496Q1000 516 1043 489Q1098 454 1147 468L1102 494Q1160 511 1240 466Q1176 523 1116 515Q1074 502 1051 516Q1007 544 966 496Z"/>
            <path fill="url(#mm-ore)" d="M982 497Q950 558 890 549Q933 582 989 539Q1012 515 1011 503Z"/>
            <path fill="#fff4dc" d="M1005 509Q956 577 898 552Q955 555 983 503Z"/>
            <path fill="#9a682e" d="M1001 504Q1006 514 976 540L994 514Z"/>
            <path d="M1097 372C1117 320 1138 272 1195 263Q1239 256 1270 224C1282 346 1233 385 1166 389Q1127 388 1097 372Z" fill="url(#mm-flame)" stroke="url(#mm-ore)" stroke-width="2.4"/>
            <path d="M1119 365Q1138 302 1201 285Q1232 276 1259 246C1250 319 1218 365 1162 365Q1152 361 1166 345Q1144 362 1119 365Z" fill="url(#mm-fur)"/>
            <path d="M1151 350Q1170 314 1207 305Q1238 293 1256 250Q1240 347 1175 354Q1216 335 1219 310Q1188 320 1151 350Z" fill="url(#mm-ore)"/>
            <path d="M923 414Q937 317 1049 289Q1000 305 976 333Q1055 293 1109 300Q1058 311 1027 337Q967 337 923 414Z" fill="url(#mm-jade)"/>
            <path d="M935 405Q966 330 1042 319Q971 342 994 366Q1017 377 1043 350C1021 403 966 382 978 357Z" fill="url(#mm-ore)"/>
            <path d="M922 408C930 369 957 307 1053 285Q1094 271 1164 291" fill="none" stroke="#ffecc4" stroke-width="3"/>
            <path d="M960 421Q999 375 1064 385L1040 396Q1088 394 1109 366C1093 409 1034 402 1015 406Q989 408 960 421Z" fill="url(#mm-ore)"/>
            <path d="M964 422Q1013 374 1076 377L1056 387Q1099 376 1103 356C1101 399 1056 396 1012 397Q990 398 964 422Z" fill="#111129"/>
            <ellipse cx="1012" cy="429" rx="64" ry="53" fill="url(#mm-light)" opacity=".46"/>
            <path d="M970 440Q992 407 1020 412Q1051 417 1077 405C1049 433 1019 472 970 440Z" fill="#0d0b1b"/>
            <g id="mm-gaze">
              <path d="M979 438Q997 410 1047 422Q1013 455 979 438Z" fill="url(#mm-ore)"/>
              <g id="mm-pupil">
                <ellipse cx="1007" cy="431" rx="10.5" ry="12" fill="#351d22"/>
                <ellipse cx="1004" cy="432" rx="6" ry="8.5" fill="#090a19"/>
                <circle cx="1011" cy="426" r="3.7" fill="#fffbda"/>
                <circle cx="996" cy="435" r="2" fill="#fffeee"/>
              </g>
            </g>
            <path d="M973 451Q1034 472 1082 408Q1043 482 973 451Z" fill="url(#mm-ore)"/>
            <path d="M1015 469C1104 452 1091 379 1166 402Q1113 401 1105 447C1119 423 1159 424 1158 451C1157 467 1136 476 1125 461C1117 445 1140 435 1144 450C1134 441 1128 453 1135 457C1150 465 1162 427 1126 442C1097 460 1112 473 1067 483Q1017 476 983 491Q1000 481 1015 469Z" fill="url(#mm-flame)"/>
            <path d="M1024 473Q1076 459 1095 421C1114 380 1165 425 1217 386Q1184 417 1131 410C1087 408 1116 477 1024 473Z" fill="url(#mm-ore)"/>
            <g fill="none" stroke="url(#mm-ore)" stroke-width="1.45">
              <path d="M925 406Q958 398 965 427Q962 454 942 446Q933 440 938 431Q944 421 951 431Q955 437 948 438M912 451Q949 466 926 482Q916 489 912 480M891 484Q924 503 903 522M875 500Q898 531 859 545M838 509Q823 522 836 539M813 532Q798 555 825 575"/>
              <path d="M917 422Q942 414 948 423M903 469L915 467M786 496Q777 523 811 542M1140 372Q1242 405 1260 262"/>
            </g>
            <path fill="url(#mm-ore)" d="M930 391L944 376L942 393L931 401ZM966 443L974 464L961 478L958 458Z"/>
            <path d="M1083 509C1126 546 1211 520 1238 492C1194 539 1208 558 1164 579Q1184 562 1177 544Q1167 601 1102 629C1147 594 1110 542 1083 509Z" fill="url(#mm-deep)"/>
            <path d="M1091 523C1166 554 1141 586 1103 627Q1168 596 1158 552Q1198 543 1219 519M981 463Q1003 477 1018 468" stroke="url(#mm-ore)" stroke-width="1.7" fill="none"/>
            <circle cx="1170" cy="386" r="10" fill="#31244b" stroke="url(#mm-ore)" stroke-width="2"/>
            <use href="#mm-spark" transform="translate(1170 386) scale(.62)" fill="#ffdf96"/>
          </g>
          <g id="mm-contours" fill="none" stroke-linecap="round" stroke-linejoin="round">
            <path d="M1077 512Q1106 587 1050 626C1095 610 1124 578 1114 542" fill="url(#mm-fur)" stroke="url(#mm-ore)" stroke-width="1.4"/>
            <path d="M1131 635Q1160 635 1196 604C1268 549 1352 577 1432 505C1370 581 1284 567 1220 603Q1271 577 1314 596Q1241 580 1208 635Q1186 666 1151 671" fill="url(#mm-deep)" stroke="url(#mm-whisker)" stroke-width="1.15"/>
            <path d="M1086 664C1160 668 1167 626 1214 603M1098 678Q1187 678 1201 637T1267 591M1136 681Q1203 656 1215 624T1291 590" stroke="url(#mm-ore)" opacity=".76" stroke-width="1.5"/>
            <path d="M1166 682C1366 502 1450 679 1551 555" stroke="url(#mm-whisker)" stroke-dasharray=".3 6" stroke-width="2.2" opacity=".86"/>
            <path d="M1182 444C1283 466 1339 304 1497 380M1183 451C1283 475 1331 316 1497 389M1183 459C1285 483 1328 327 1497 397" stroke="url(#mm-whisker)" stroke-width="1.2" opacity=".55"/>
            <path d="M1213 588Q1323 599 1416 551T1618 540" stroke="url(#mm-whisker)" stroke-dasharray=".1 7 .1 9" stroke-width="3"/>
            <path d="M1081 339C1052 360 1028 388 1005 362Q1007 348 1028 345Q1044 339 1038 354C1034 363 1022 360 1026 354" stroke="#e0bd8b" stroke-width="1.6"/>
            <g id="mm-tassel">
              <path d="M1191 400L1191 427L1200 438L1209 427L1209 408" stroke="#f5ca87" stroke-width="1.25"/>
              <path d="M1200 438L1206 449L1200 462L1194 449Z" fill="url(#mm-ore)"/>
              <path d="M1200 465V492M1196 468L1195 486M1204 468L1205 486" stroke="url(#mm-ore)" stroke-width="1.3"/>
            </g>
            <path d="M1047 295Q984 301 943 356M1008 318Q942 359 933 387M816 569Q852 581 881 565M976 451Q1000 465 1027 454" stroke="#ffe0a4" stroke-width="1.8" stroke-dasharray=".1 5"/>
          </g>
          <circle id="mm-glint" cx="1010" cy="429" r="48" fill="url(#mm-light)"/>
        </g>
      </g>
    </g>
    <g id="mm-ocean" fill="none" stroke-linejoin="round" stroke-linecap="round">
      <circle cx="1140" cy="445" r="518" fill="url(#mm-blueGlow)" opacity=".8"/>
      <g id="mm-cloudsBack" opacity=".83">
        <use href="#mm-cloudSpray" transform="translate(639 518) rotate(-16) scale(1.2 .97)"/>
        <use href="#mm-cloudSpray" transform="translate(966 286) rotate(12) scale(1.16 .93)" opacity=".76"/>
        <use href="#mm-cloudSpray" transform="translate(1134 595) rotate(-11) scale(1.55 1.2)" opacity=".66"/>
        <use href="#mm-stream" x="743" y="412" stroke="url(#mm-whisker)" stroke-width="1.8"/>
        <use href="#mm-stream" x="724" y="402" stroke="#ffecca" stroke-width="2.8" stroke-dasharray=".1 9 .1 6 .1 11"/>
        <g color="#fff2bb">
          <use href="#mm-stardust" x="707" y="311"/>
          <use href="#mm-stardust" x="1200" y="172"/>
        </g>
      </g>
      <g id="mm-floatWhale" fill="none" stroke-linecap="round" stroke-linejoin="round">
        <g transform="translate(1119 435) rotate(13)">
          <path d="M-89 12Q19 32 83 146Q23 131 -99 63Z" fill="url(#mm-fin)" stroke="url(#mm-whisker)" stroke-width="1.8"/>
          <path d="M78 -50Q107 -53 116 -66Q125 -73 125 -48L138 -31" fill="#659cd9" stroke="#f9ebe0" stroke-width="1.4"/>
          <g id="mm-flukes">
            <path d="M205 34C265 26 249 -39 308 -76Q341 -97 365 -94C325 -74 362 -30 291 4Q285 8 294 10C339 19 327 62 358 80Q305 79 267 43Q248 27 203 58Z" fill="url(#mm-back)" stroke="url(#mm-whisker)" stroke-width="2.4"/>
            <path d="M247 28C284 12 272 -55 357 -92C304 -63 340 -29 272 4Q312 -17 321 -40Q303 -5 247 28ZM272 20Q322 30 346 74Q301 58 272 20Z" fill="url(#mm-fin)"/>
            <path d="M255 24Q279 -8 329 -36M264 29Q316 28 344 74M266 12Q291 -42 327 -68" stroke="#ffe9a7" stroke-width="1.3"/>
            <path d="M257 28Q289 -17 337 -51M275 38Q321 43 347 76" stroke="#fff4c9" stroke-width="2.7" stroke-dasharray=".1 6"/>
          </g>
          <path d="M-360 -31C-341 -82 -219 -148 -113 -135C6 -125 83 -76 145 -15Q201 36 249 21Q262 28 258 39Q223 74 138 53C16 27 -24 84 -174 82C-291 79 -359 30 -360 -31Z" fill="url(#mm-back)" stroke="url(#mm-whisker)" stroke-width="2.8"/>
          <path d="M-358 -15Q-330 57 -191 32Q-76 22 -6 -29C80 -81 180 85 254 33Q214 76 127 54C-1 30 -68 100 -215 78Q-342 55 -358 -15Z" fill="url(#mm-belly)"/>
          <path d="M-357 -19Q-331 25 -228 8C-128 -10 -82 -52 -27 -40C65 -18 153 69 247 35Q200 49 143 26C45 -7 38 -60 -58 -48C-160 -28 -264 34 -357 -19Z" fill="url(#mm-fur)"/>
          <path d="M-351 -41C-244 -73 -190 -132 -67 -107Q-242 -121 -334 -30Q-277 -63 -237 -67Q-305 -40 -326 -21Q-336 -27 -351 -25Z" fill="url(#mm-jade)" opacity=".82"/>
          <path d="M-355 -25Q-212 -60 -158 -91Q-111 -119 12 -85Q-94 -125 -174 -92Q-281 -49 -355 -25Z" fill="#e4fcff" opacity=".76"/>
          <path d="M-281 -85Q-103 -185 59 -60Q-59 -130 -189 -104L-159 -115Q-218 -116 -281 -85Z" fill="#e9fdff" opacity=".52"/>
          <g stroke="#433d78" stroke-width="1.6" opacity=".83">
            <path d="M-349 -10Q-278 51 -70 -1"/>
            <path d="M-346 -7Q-286 55 -80 10"/>
            <path d="M-343 -4Q-294 59 -90 21"/>
            <path d="M-340 -1Q-302 63 -100 32"/>
            <path d="M-337 2Q-310 67 -110 43"/>
            <path d="M-334 5Q-318 71 -120 54"/>
            <path d="M-331 8Q-326 75 -130 65"/>
            <path d="M-328 11Q-334 79 -140 76"/>
          </g>
          <path d="M-357 -19Q-323 38 -193 4T-66 -42Q-224 16 -302 5Q-325 4 -357 -19Z" fill="#ffedba"/>
          <path d="M-349 -28Q-220 2 -125 -66Q-42 -120 65 -45T245 32M-254 -28Q-156 -52 -75 -77Q-10 -97 51 -49M-13 -64Q74 -18 117 -2" stroke="url(#mm-ore)" stroke-width="1.7"/>
          <path d="M-300 -66Q-188 -166 -27 -92T158 3M-331 -25C-203 -8 -231 -110 -41 -92M-237 -25Q-73 -116 13 -63T207 27" stroke="#fff4ca" stroke-width="3.6" stroke-dasharray=".1 11 .1 6 .1 15 .1 4"/>
          <path d="M-234 -16Q-214 -34 -195 -24Q-222 -3 -234 -16Z" fill="#171634" stroke="#ead3a4" stroke-width="1.6"/>
          <circle cx="-218" cy="-20" r="4" fill="#fff2c8"/>
          <g id="mm-flipper">
            <path d="M-96 -17C-65 26 -12 24 22 93C41 128 68 138 82 147C-3 156 -112 77 -140 19" fill="url(#mm-fin)" stroke="url(#mm-whisker)" stroke-width="2.2"/>
            <path d="M-113 10Q-66 14 -38 55T63 142Q-13 114 -46 68Z" fill="url(#mm-jade)"/>
            <path d="M-125 18C-92 77 -7 131 70 144M-110 1C-67 40 -50 8 5 87" stroke="#ffdc94" stroke-width="1.4"/>
            <path d="M-123 28Q-15 143 63 144" stroke="#fff0b8" stroke-width="3.2" stroke-dasharray=".1 9 .1 6"/>
          </g>
        </g>
      </g>
      <g id="mm-cloudsFront" fill="none" stroke-linecap="round" stroke-linejoin="round" opacity=".77">
        <use href="#mm-cloudSpray" transform="translate(650 658) rotate(-10) scale(1.03 .91)"/>
        <use href="#mm-cloudSpray" transform="translate(1098 682) rotate(-4) scale(1.47 1.17)"/>
        <use href="#mm-stream" x="719" y="660" stroke="url(#mm-whisker)" stroke-width="1.8"/>
        <use href="#mm-stream" x="719" y="647" stroke="#fff3cf" stroke-width="2.6" stroke-dasharray=".1 12 .1 6"/>
        <use href="#mm-plume" transform="translate(616 657) scale(.96 .82)" color="#fff0cd" opacity=".74"/>
        <g color="#fff4cb">
          <use href="#mm-stardust" x="830" y="447"/>
          <use href="#mm-stardust" x="1228" y="415"/>
        </g>
        <circle cx="808" cy="568" r="42" fill="url(#mm-light)"/>
        <use href="#mm-spark" x="808" y="568" fill="#fff3dc"/>
      </g>
    </g>
    <g id="mm-coast">
      <use href="#mm-ridgeline"/>
      <g id="mm-lake">
        <path d="M-50 721Q78 661 180 727T404 745Q526 687 670 762C779 824 830 706 932 719S1028 801 1203 685Q1322 606 1449 674T1646 620V986H-50Z" fill="url(#mm-mountain)" opacity=".82"/>
        <path d="M-40 711C128 634 142 791 352 750S503 717 691 776C779 804 935 649 1073 716S1328 674 1426 617S1571 596 1641 637" fill="none" stroke="url(#mm-whisker)" stroke-width="1.2"/>
        <path d="M-8 730C140 717 223 842 447 763S754 798 869 777C1053 742 1059 795 1234 740S1482 714 1654 560L1654 975H-8Z" fill="url(#mm-fur)" opacity=".91"/>
        <use href="#mm-plume" transform="translate(-188 766) scale(.88 .33)" color="#bbb3eb" opacity=".35"/>
        <use href="#mm-plume" transform="translate(748 779) scale(1 .86)" color="#b5bbee" opacity=".64"/>
        <use href="#mm-plume" transform="translate(850 787) scale(.93 .58)" color="#d7afff" opacity=".51"/>
        <path d="M850 771Q1030 703 1175 741T1436 683Q1526 625 1643 641" fill="none" stroke="url(#mm-whisker)" stroke-width="1.7"/>
        <path d="M923 762C1036 718 1164 782 1293 744S1491 611 1660 634" fill="none" stroke="#f9d9af" stroke-dasharray="1 8" stroke-width="2"/>
      </g>
      <rect id="mm-nightSea" y="711" width="1600" height="249" fill="url(#mm-pool)"/>
      <rect id="mm-daySea" y="580" width="1600" height="380" fill="url(#mm-pale)"/>
    </g>
    <g id="mm-shimmer">
      <ellipse cx="700" cy="770" rx="152" ry="15" fill="url(#mm-light)" opacity=".4"/>
      <ellipse cx="700" cy="757" rx="44" ry="59" fill="url(#mm-light)" opacity=".5"/>
      <g transform="translate(700 771)" color="var(--water)">
        <use href="#mm-ripples"/>
        <ellipse class="tide" rx="92" ry="9" fill="none" stroke="currentColor"/>
        <ellipse class="tide" rx="92" ry="9" fill="none" stroke="currentColor" style="animation-delay:-2.6s"/>
      </g>
      <use href="#mm-spark" transform="translate(700 764) scale(.55)" fill="#ffdf9d"/>
    </g>
    <g id="mm-mist">
      <use href="#mm-rising"/>
      <g fill="var(--ember)">
        <use href="#mm-spark" transform="translate(695 518) scale(.66)"/>
        <use href="#mm-spark" transform="translate(752 447) scale(.62)"/>
        <circle cx="671" cy="558" r="2.5"/>
        <circle cx="725" cy="462" r="2"/>
        <circle cx="661" cy="508" r="2.2"/>
      </g>
    </g>
    <g id="mm-feast" stroke-linecap="round" fill="none">
      <circle cx="802" cy="470" r="219" fill="url(#mm-vortex)" opacity=".67"/>
      <g id="mm-spindles" transform="translate(808 467)">
        <circle r="85" stroke="#ffdfae" stroke-width="1" stroke-dasharray="174 232 49 151"/>
        <circle r="96" stroke="#ffdfae" stroke-width="3" stroke-dasharray=".1 6 .1 7"/>
        <circle r="116" stroke="#fff6db" stroke-width="1.2" stroke-dasharray="103 149 172 52" opacity=".65"/>
      </g>
      <path id="mm-ribbon" d="M1198 739C888 624 753 908 667 699S919 552 730 492Q683 434 805 466" stroke="url(#mm-whisker)" stroke-width="1.8"/>
      <use href="#mm-ribbon" transform="translate(-17 11)" stroke-dasharray="1 9"/>
      <use href="#mm-ribbon" transform="translate(670 462) scale(1.2 1.04) translate(-670 -462)" stroke-dasharray="1 14"/>
      <path d="M636 625C548 504 704 343 810 467M656 736Q753 694 726 606T810 466" stroke="var(--ember)" stroke-width="3" stroke-dasharray=".2 11 .6 7"/>
      <path d="M730 835C895 788 567 665 672 560Q716 529 727 472Q743 454 806 465" stroke="#cde7ff" stroke-width="1.5" opacity=".86"/>
      <path d="M1378 690C1070 592 940 784 836 662S651 538 674 475Q691 391 806 465" stroke="url(#mm-whisker)" stroke-width="1.3" opacity=".7"/>
      <path d="M938 774C743 780 650 710 690 654C760 573 868 686 782 477" stroke="#ffe7b1" stroke-width="3.4" stroke-dasharray=".1 11"/>
      <circle cx="809" cy="468" r="65" fill="url(#mm-light)"/>
      <g id="mm-ember">
        <use href="#mm-spark" transform="translate(809 468) scale(2.24)" fill="#fff7d6"/>
      </g>
      <g color="var(--ember)">
        <use href="#mm-stardust" x="600" y="477"/>
        <use href="#mm-stardust" x="612" y="599"/>
      </g>
    </g>
    <g id="mm-seed">
      <g id="mm-wander">
        <g id="mm-pearl">
          <circle r="169" fill="url(#mm-blueGlow)" opacity=".67"/>
          <circle r="105" fill="url(#mm-light)" opacity=".85"/>
          <circle r="64" stroke="#fff3cd" stroke-width="2" fill="url(#mm-glass)"/>
          <path d="M-50 29Q-27 32 -8 15L1 21L21 11L40 26L52 18Q27 77 -35 46Z" fill="#554583" opacity=".9"/>
          <path d="M-49 32L-31 22L-16 34L7 23L29 35L53 26Q-1 82 -49 32Z" fill="#292556"/>
          <path d="M-46 31L-32 23L-23 30M-21 35L7 24L14 29M10 44H-12M-25 41H23M-38 37H-8M8 37H39M-6 49H5" fill="none" stroke="#f5c79d" stroke-width=".9"/>
          <circle cx="5" cy="9" r="8.4" fill="#ffedb9"/>
          <circle cx="5" cy="9" r="33" fill="url(#mm-light)"/>
          <path d="M-57 -2A56 56 0 0 1 -2 -57M50 23A54 54 0 0 1 -2 54" fill="none" stroke="#fffadf" stroke-width="1.6"/>
          <g id="mm-seedOrbit" fill="none" stroke="#ffe6af">
            <circle r="72" stroke-width=".65"/>
            <circle r="78" stroke-width="1.8" stroke-dasharray="1 7" opacity=".86"/>
            <path d="M52 -39C138 -56 101 -24 38 3S-135 48 -94 18Q-83 11 -59 0" stroke-width="1.3"/>
            <path d="M47 -45C146 -68 104 -23 44 5S-149 55 -95 13L-59 -2" stroke-width=".84" opacity=".68"/>
          </g>
          <circle cx="-61" cy="-40" r="29" fill="url(#mm-light)"/>
          <use href="#mm-spark" transform="translate(-61 -40) scale(1.3)" fill="#fff7d7"/>
          <use href="#mm-spark" transform="translate(63 36) scale(.81)" fill="#fffadb"/>
          <circle cx="90" cy="-36" r="2.9" fill="#fff5c7"/>
        </g>
        <g id="mm-baby">
          <use href="#mm-whale" transform="translate(-1 -4) rotate(-12) scale(.96)"/>
        </g>
      </g>
    </g>
  </svg>
</template>
