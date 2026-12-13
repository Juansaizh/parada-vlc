package com.example.data.remote

import com.example.data.local.EmtStopEntity

/**
 * Curated bootstrap catalog of real València EMT stops used ONLY until the first live sync
 * from Open Data València / Geoportal València populates the full ~1,100-stop directory.
 */
object ValenciaSeedStops {
    val initialStops: List<EmtStopEntity> = listOf(
        EmtStopEntity(508, "Pl. de l'Ajuntament - Cotanda", "4, 6, 8, 9, 11, 16, 28, 32, 70, 71, C1", 39.4699, -0.3763, ""),
        EmtStopEntity(2279, "Pl. de l'Ajuntament - Periodista Azzati", "6, 7, 8, 10, 11, 14, 15, 19, 32, 35, 40, 70, 71, 81", 39.4694, -0.3771, ""),
        EmtStopEntity(2070, "Xàtiva - Estació del Nord", "7, 8, 10, 14, 15, 19, 35, 40, 63, C2", 39.4669, -0.3773, ""),
        EmtStopEntity(512, "Colón - Porta de la Mar", "6, 8, 10, 13, 14, 15, 19, 24, 25, 32, 40, 70, 81, 94, 95, C2", 39.4718, -0.3694, ""),
        EmtStopEntity(2216, "Colón - Metro Colón", "8, 10, 13, 14, 15, 32, 40, 70, 71, 81", 39.4702, -0.3712, ""),
        EmtStopEntity(1485, "Blasco Ibáñez - Facultat de Geografia", "30, 31, 71, 81, 89, 93", 39.4783, -0.3596, ""),
        EmtStopEntity(1488, "Blasco Ibáñez - Hospital Clínic", "9, 12, 30, 31, 70, 71, 81, 89, 93", 39.4790, -0.3622, ""),
        EmtStopEntity(1501, "Aragó - Mestalla", "10, 12, 30, 31, 32, 71, 89, 93, C3", 39.4743, -0.3583, ""),
        EmtStopEntity(1750, "Ciutat de les Arts i les Ciències", "13, 14, 15, 24, 25, 35, 94, 95, 99", 39.4557, -0.3543, ""),
        EmtStopEntity(791, "Russafa - Sueca", "6, 7, 8, 14, 15, 19, 35, C2", 39.4628, -0.3739, ""),
        EmtStopEntity(821, "Gran Via Marqués del Túria - Cánovas", "13, 19, 40, 79, 80, 92, 93, C2", 39.4680, -0.3666, ""),
        EmtStopEntity(1123, "Tarongers - Universitat Politècnica", "18, 29, 30, 40, 71, 81, 93, 98, 99", 39.4796, -0.3430, ""),
        EmtStopEntity(1642, "Passeig Marítim - Platja de la Malva-rosa", "19, 31, 32, 92, 93, 98, 99", 39.4754, -0.3248, ""),
        EmtStopEntity(614, "Torres dels Serrans - Comte de Trénor", "4, 6, 11, 16, 26, 28, 94, 95, C1, C2", 39.4794, -0.3758, ""),
        EmtStopEntity(934, "Pl. d'Espanya - Sant Vicent Màrtir", "9, 10, 11, 27, 60, 62, 64, 71, 72, 73, C2", 39.4659, -0.3812, ""),
        EmtStopEntity(1312, "Benimaclet - Emili Baró", "10, 12, 70, 98", 39.4856, -0.3609, ""),
        EmtStopEntity(1204, "Campanar - Av. Pius XII", "62, 64, 67, 92, 94, 95, 98, 99, C3", 39.4816, -0.3917, ""),
        EmtStopEntity(1845, "Patraix - Gaspar Aguilar", "9, 10, 71, 72, 73, 99, C3", 39.4577, -0.3919, ""),
        EmtStopEntity(1912, "Estació Joaquín Sorolla - Jesús", "9, 10, 27, 64, 89, 90, C3", 39.4596, -0.3821, ""),
        EmtStopEntity(1402, "Avinguda del Port - Serradora", "4, 19, 30, 92, 95", 39.4631, -0.3435, "")
    )
}
