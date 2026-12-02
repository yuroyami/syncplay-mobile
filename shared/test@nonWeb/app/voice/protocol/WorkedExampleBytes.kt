package app.voice.protocol

/** The bytes of `docs/VOICE_PROTOCOL.md`, section "Worked examples". */
object WorkedExampleBytes {
    val TWO_USERS: List<Pair<String, String>> = listOf(
        "Alice voice entry" to
            "AYUg8AmJMKdUdIt93LQ-91oNvzoNJjga9OukqY6qm05q",
        "Bob voice entry" to
            "Ad6e2317fcG001thwuzkNTc_g0PIW3hnTa38fhRviCtP",
        "Alice control line (request), lost" to
            "[voice] AQEAAQABFMsAcQrDUAYgAQ24AAAAAAAAAAAAAAAKw1A",
        "Alice control line, sent again after 3 s" to
            "[voice] AQEAAQABFMsAcQrDUAYgAQ24AAAAAAAAAAAAAAAKw1A",
        "Bob control line (answer)" to
            "[voice] AQAAAQABFMYzZBScQA",
        "Link info (side A is Alice)" to
            "6c696e6b018520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6ade9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f00010001",
        "Key A to B" to
            "67b9528b42b5ea85093bccbfd4fe40a86c85b1074a2742f56fb2396848b97243",
        "Key B to A" to
            "86f0ef3916b3e1215a5db59355d04de32ba36a1dfa0dffc99b6ac38011581318",
        "Link id A to B" to
            "f7ace44e",
        "Link id B to A" to
            "72c17bed",
        "Alice probe 1 (counter 0)" to
            "01f7ace44e00000000000000003129e632f892b106d55d7c48cb852e0bf6a4d6c872",
        "Bob probe reply 1 (counter 0)" to
            "0272c17bed000000000000000057705cc37a5e45b8a15cdc43c49f385dec7bf553",
        "Alice probe 2, nominates the path (counter 1)" to
            "01f7ace44e000000000000000199730b0515bda3725bc53e1029b974c5ff29299749",
        "Alice talk start (counter 2)" to
            "04f7ace44e00000000000000022d1ef7a27f1d50409dd93fe2a74b56abfab402ff21f5ef8473de",
        "Alice sound, timestamp 0 (counter 3)" to
            "03f7ace44e00000000000000036258c753c2a71db712208db3a19acade44c9fd7b10207f",
        "Alice sound, timestamp 960 (counter 4), lost" to
            "03f7ace44e00000000000000049acd6a5699d1dba8068e7cb9797cd9227fa08b394d77ba",
        "Alice sound, timestamp 1920 (counter 5)" to
            "03f7ace44e000000000000000592a01285cba60712b2ae15de73903a2df860d421b56b09",
        "Alice talk end, timestamp 2880 (counter 6)" to
            "04f7ace44e0000000000000006b657cf4fa414a68f7e9ba743d1d02ef6b8526601ec4956599d96",
        "Bob loss report: 2 received, 1 lost (counter 1)" to
            "0472c17bed00000000000000010fb2d848e279907ba7151e0ef10ff929d0e1484a93f4af90d3f1",
    )

    val GROUP_JOIN: List<Pair<String, String>> = listOf(
        "Carol voice entry" to
            "AdwsyjHo5Du9kd_35HXMozR-tHgQfVvXZaukrkoww11E",
        "Dave voice entry" to
            "AWs-5nRjWDy-PcCP6dB2XCZm_1IQ3VJ8nYcF5EknyA1V",
        "Dave control line (request)" to
            "[voice] AQEAAQABFMAAAiygKA",
        "Alice control line (answer at once, first by name)" to
            "[voice] AQAAAQACFMsAcQrDUA",
        "Bob sealed descriptor for Dave" to
            "0100010001ec51b621dd3cc39d5c2b4297388320039608d42ed827620d14c7d93c3305eff2",
        "Carol sealed descriptor for Dave" to
            "01000100014464c5399ed996d7771aa4152049da2b2168efd6d09958dd55dc4baea5b7cb4479e9",
        "Bob to Alice: forward request for Dave (counter 0)" to
            "0572c17bed0000000000000000567418a3875d7b906c0acead81e0486ba8a2bc9b7189da6f34cdd04f8f5965ddc632980b8e6e9a47d48019ea24ae362dc647317a5c9af650786d8d5e4a03ee",
        "Carol to Alice: forward request for Dave (counter 0)" to
            "057f283e7e0000000000000000cf5589ebc5673a3fc9f937c1b3b2008da9ad8cae52a49e3f8c00f5696e51c2c54123f82c2495462a68891df19dd77b9f0938afc716709d3ce599ac057b0162f6b0",
        "Alice to Dave: Bob's descriptor (counter 0), lost" to
            "05b2038d57000000000000000006a52b9b90fc6dbf196cfd439075947451664adf7d70a231cca4b9d5e1aeb3142757a8605c6fa6ac55a1d79d953bbdbd591a5b0434311261c16429833686",
        "Alice to Dave: Carol's descriptor (counter 1)" to
            "05b2038d570000000000000001852cdb2b43d8b54ee39106644a3368423e2e3be59af0259dfecf268ed8a5a036ec53df6bd8a0db54d9e968ed4f45ab75bd4b9b48d509f0d1a8416a4b208f71c85098",
        "Dave to Alice: Carol's descriptor opened (counter 0)" to
            "050fea255300000000000000007a9f101375527808a5461beb27769dfe7e98015270ddffdc92f542",
        "Alice to Carol: delivery report (counter 0)" to
            "0545c784860000000000000000d68f454d716b950a2c3865853b06a1cb2a9a8f6f0f48bc480fd8",
        "Bob control line after 5 s without a delivery report" to
            "[voice] AQAAAQABFMYzZBScQA",
    )
}
